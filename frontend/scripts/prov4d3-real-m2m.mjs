import { chromium } from '@playwright/test';
import { randomUUID } from 'node:crypto';
import { createInterface } from 'node:readline/promises';
import { Writable } from 'node:stream';

const ROOT = '/internal/api/v1/administration';
const mode = process.argv[2];
const scopes = ['payment.read', 'payment.initiate'];
let stage = 'preflight';
let browser;
let terminal;
let secret;

function check(condition, message) {
  if (!condition) throw new Error(message);
}

function origin(value) {
  const url = new URL(value);
  check(
    ['http:', 'https:'].includes(url.protocol) &&
      ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname) &&
      !url.username &&
      !url.password &&
      url.pathname === '/' &&
      !url.search &&
      !url.hash,
    'Loopback origin required',
  );
  return url.origin;
}

function equalScopes(a, b) {
  return Array.isArray(a) && a.length === b.length && new Set(a).size === a.length &&
    b.every((scope) => a.includes(scope));
}

async function askSecret() {
  terminal.close();
  const muted = new Writable({ write(_chunk, _encoding, callback) { callback(); } });
  const hidden = createInterface({ input: process.stdin, output: muted, terminal: true });
  process.stdout.write('Secret du client de laboratoire (saisie masquee) : ');
  try {
    return await hidden.question('');
  } finally {
    hidden.close();
    process.stdout.write('\n');
    terminal = createInterface({ input: process.stdin, output: process.stdout });
  }
}

async function run() {
  check(['withdraw', 'revoke'].includes(mode), 'Usage: node scripts/prov4d3-real-m2m.mjs withdraw|revoke');
  check(process.stdin.isTTY && process.stdout.isTTY && !process.env.CI, 'Interactive local terminal required');
  const ui = origin(process.env.PROV4D3_UI || 'http://127.0.0.1:4201');
  const kc = origin(process.env.PROV4D3_KEYCLOAK || 'http://localhost:8180');
  const realm = process.env.PROV4D3_REALM || 'sixpay-m2m-local';
  const audience = process.env.PROV4D3_AUDIENCE || 'sixpay-api';
  check(/^[A-Za-z0-9._-]+$/.test(realm), 'Invalid laboratory realm');
  const issuer = `${kc}/realms/${realm}`;
  const client = `sixpay-m2m-prov4d3-${mode}-${randomUUID()}`;
  terminal = createInterface({ input: process.stdin, output: process.stdout });
  console.log(`UI=${ui}; realm=${realm}; client=${client}`);
  check((await terminal.question('Confirmer laboratoire isole, backend et IAM prets, nouveau client: LAB-ONLY ? ')) === 'LAB-ONLY', 'Laboratory not confirmed');
  browser = await chromium.launch({ headless: false });
  const context = await browser.newContext({ baseURL: ui });
  const page = await context.newPage();
  // No request interception, trace, screenshots, storageState or automatic retry.
  await page.goto('/login');
  await terminal.question('Connectez-vous comme ADMIN dans Chromium (mot de passe non expire), puis Entree ici. ');
  const me = await page.request.get('/api/v1/auth/me', { maxRedirects: 0 });
  check(me.status() === 200, 'Real session unavailable');
  const user = await me.json();
  check(user.authenticated === true && user.roles?.includes('ADMIN') && !user.passwordChangeRequired, 'Human ADMIN required');
  await page.goto('/administration/m2m');
  const select = page.getByLabel('Partenaire existant');
  await select.waitFor();
  await terminal.question('Selectionnez un partenaire ACTIF dans Angular (pagination possible), puis Entree ici. ');
  const partnerId = await select.inputValue();
  check(partnerId, 'Partner selection required');
  const detail = await page.request.get(`/api/v1/partners/${encodeURIComponent(partnerId)}`, { maxRedirects: 0 });
  check(detail.status() === 200, 'Partner read failed');
  const partner = await detail.json();
  check(partner.status === 'ACTIVE' && typeof partner.partnerIdentifier === 'string' && partner.partnerIdentifier, 'Active partner required');
  await page.getByLabel('Identifiant technique').fill(client);
  const policyPath = `${ROOT}/m2m-entitlements/${client}`;
  const pre = await page.request.get(policyPath, { maxRedirects: 0 });
  check(pre.status() === 404, 'New identity absence not confirmed; stop');

  async function clickResponse(path, method, button) {
    const waiting = page.waitForResponse((response) =>
      new URL(response.url()).origin === ui && new URL(response.url()).pathname === path &&
      response.request().method() === method, { timeout: 45000 });
    const [response] = await Promise.all([waiting, button.click()]);
    check(response.status() === 200, `HTTP ${response.status()} at ${stage}`);
    if (method !== 'GET') {
      const headers = await response.request().allHeaders();
      check(Boolean(headers['x-xsrf-token']) && !headers.authorization, 'Expected human session and CSRF not observed');
      const body = response.request().postDataJSON();
      check(body.partnerIdentifier === partner.partnerIdentifier && typeof body.correlationId === 'string' && body.correlationId, 'Invalid command association or correlation');
      console.log(`${stage}: HTTP 200 correlation=${body.correlationId}`);
    }
    return response;
  }

  async function lifecycle(action, path, enabled) {
    stage = action;
    await page.getByRole('button', { name: action, exact: true }).click();
    const response = await clickResponse(path, 'POST', page.getByRole('button', { name: 'Confirmer la commande' }));
    const body = response.request().postDataJSON();
    const result = await response.json();
    check(body.clientId === client && result.clientId === client && result.partnerIdentifier === partner.partnerIdentifier && result.keycloakEnabled === enabled && result.machineAssociationEnabled === enabled, 'Lifecycle response mismatch');
    console.log(`${stage}: confirmed Keycloak/Security=${enabled}`);
  }

  async function readPolicy(expected, version) {
    stage = 'read policy';
    const response = await clickResponse(policyPath, 'GET', page.getByRole('button', { name: 'Consulter les habilitations' }));
    const value = await response.json();
    check(value.clientId === client && value.partnerIdentifier === partner.partnerIdentifier && value.projectionStatus === 'CONFIRMED' && Number.isSafeInteger(value.version) && value.version >= 0 && equalScopes(value.desiredScopes, expected) && equalScopes(value.effectiveScopes, expected), 'Policy mismatch');
    if (version !== undefined) check(value.version === version, 'Policy version mismatch');
    await page.getByText(`CONFIRMED — version ${value.version}`, { exact: true }).waitFor();
    return value.version;
  }

  async function replace(expected, version) {
    stage = 'replace entitlements';
    for (const scope of ['payment.read', 'payment.initiate', 'payment.confirmation.read', 'payment.confirmation.verify', 'payment.confirmation.resend']) {
      await page.getByRole('checkbox', { name: scope, exact: true }).setChecked(expected.includes(scope));
    }
    await page.getByLabel('Motif du changement').fill(`PROV-4D.3 ${mode}`);
    await page.getByRole('button', { name: 'Préparer le remplacement' }).click();
    const response = await clickResponse(policyPath, 'PUT', page.getByRole('button', { name: 'Confirmer les habilitations' }));
    const body = response.request().postDataJSON();
    const value = await response.json();
    check(body.expectedVersion === version && equalScopes(body.scopes, expected) && body.reason === `PROV-4D.3 ${mode}`, 'Replacement payload mismatch');
    check(value.clientId === client && value.partnerIdentifier === partner.partnerIdentifier && value.projectionStatus === 'CONFIRMED' && value.version === version + 1 && equalScopes(value.desiredScopes, expected) && equalScopes(value.effectiveScopes, expected), 'Replacement result mismatch');
    await page.getByText('Habilitations confirmées par le backend', { exact: false }).first().waitFor();
    return readPolicy(expected, version + 1);
  }

  async function token(scope, denied = false) {
    const fields = new URLSearchParams({ grant_type: 'client_credentials', client_id: client, client_secret: secret });
    if (scope) fields.set('scope', scope);
    const response = await fetch(`${issuer}/protocol/openid-connect/token`, { method: 'POST', body: fields, redirect: 'error', signal: AbortSignal.timeout(15000) });
    if (denied) {
      check([400, 401].includes(response.status), 'Disabled client unexpectedly accepted or provider unavailable');
      console.log('Keycloak: credential issuance denied');
      return null;
    }
    check(response.status === 200, 'Keycloak issuance failed');
    const value = await response.json();
    check(typeof value.access_token === 'string' && value.token_type?.toLowerCase() === 'bearer', 'Bearer token missing');
    const jwt = value.access_token;
    const claims = JSON.parse(Buffer.from(jwt.split('.')[1], 'base64url').toString('utf8'));
    check(claims.iss === issuer && claims.azp === client && [claims.aud].flat().includes(audience) && Number.isFinite(claims.exp) && claims.exp > Date.now() / 1000 + 5, 'JWT claims mismatch');
    const actual = String(claims.scope || '').split(/\s+/);
    check(scope ? scope.split(' ').every((s) => actual.includes(s)) : !actual.includes('payment.read'), 'JWT scope mismatch');
    return { jwt, exp: claims.exp };
  }

  async function payment(reference, credential, status) {
    check(credential.exp > Date.now() / 1000 + 5, 'JWT expired or too close to expiry; proof invalid');
    const response = await fetch(`${ui}/api/v1/payments/${reference}`, { headers: { Authorization: `Bearer ${credential.jwt}`, 'X-Correlation-ID': randomUUID() }, redirect: 'error', signal: AbortSignal.timeout(15000) });
    check(response.status === status, `Payment HTTP ${response.status}; expected ${status}`);
    if (status === 200) check((await response.json()).paymentReference === reference, 'Payment reference mismatch');
    console.log(`Payment: HTTP ${status}`);
  }

  await lifecycle('Provisionner', `${ROOT}/m2m-provisioning`, false);
  stage = 'secret and disabled issuance';
  secret = await askSecret();
  check(secret && !/\s/.test(secret), 'Laboratory secret required');
  await token('', true);
  await lifecycle('Activer', `${ROOT}/m2m-lifecycle/activations`, true);
  const v0 = await readPolicy([], 0);
  const noScope = await token('');
  const version = await replace(scopes, v0);
  stage = 'operator payment';
  console.log(`Create a laboratory payment with client ${client}, using the approved partner workflow and payment.initiate.`);
  const reference = (await terminal.question('Reference du paiement cree par ce client (PAY-...) : ')).trim();
  check(/^PAY-[0-9A-HJKMNP-TV-Z]{26}$/.test(reference), 'Invalid payment reference');
  // Obtain a fresh no-scope token after the operator step; no token regrant is involved.
  const unscoped = noScope.exp > Date.now() / 1000 + 5 ? noScope : await token('');
  await payment(reference, unscoped, 403);
  check((await terminal.question('Confirmer mutation finale sur ce client de test uniquement: FINAL ? ')) === 'FINAL', 'Final mutation not authorized');
  const authorized = await token('payment.read');
  await payment(reference, authorized, 200);
  if (mode === 'withdraw') {
    await replace(['payment.initiate'], version);
    stage = 'same JWT after withdrawal';
    await payment(reference, authorized, 403);
    await lifecycle('Révoquer', `${ROOT}/m2m-lifecycle/revocations`, false);
  } else {
    await lifecycle('Révoquer', `${ROOT}/m2m-lifecycle/revocations`, false);
    stage = 'same JWT after revocation';
    await payment(reference, authorized, 403);
  }
  stage = 'disabled issuance after revocation';
  await token('', true);
  console.log(`PASS automated subset ${mode}; client=${client}. Independent IAM/DB and negative ADMIN/CSRF evidence still required.`);
}

try {
  await run();
} catch {
  // Never print exceptions from HTTP/browser APIs: they can contain credentials.
  console.error(`STOP at ${stage}. No retry or compensation. Preserve correlation evidence and reconcile before any new command.`);
  process.exitCode = 1;
} finally {
  secret = undefined;
  terminal?.close();
  await browser?.close();
}
