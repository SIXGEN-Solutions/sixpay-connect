import { chromium } from '@playwright/test';
import { randomUUID } from 'node:crypto';
import { createInterface } from 'node:readline/promises';
import { Writable } from 'node:stream';

const ROOT = '/internal/api/v1/administration';
const mode = process.argv[2];
const resume = process.argv[3] === '--resume';
const scopes = ['payment.read', 'payment.initiate'];
let stage = 'preflight';
let browser;
let terminal;
let secret;
let diagnostic = "Unexpected runtime error (details withheld)";
let lastHttp = null;

function check(condition, message) {
  if (!condition) {
    diagnostic = message;
    throw new Error("Campaign assertion failed");
  }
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

// One readline instance for the whole session; never detach stdin after a secret.
let hideInput = false;
function openTerminal() {
  const output = new Writable({
    write(chunk, encoding, callback) {
      if (hideInput) callback();
      else process.stdout.write(chunk, encoding, callback);
    },
  });
  output.isTTY = true;
  output.columns = process.stdout.columns || 80;
  return createInterface({ input: process.stdin, output, terminal: true, historySize: 0 });
}

async function askSecret() {
  process.stdout.write('Secret du client de laboratoire (saisie masquee) : ');
  hideInput = true;
  try {
    return await terminal.question('');
  } finally {
    hideInput = false;
    process.stdout.write('\n');
  }
}

async function run() {
  check(['withdraw', 'revoke'].includes(mode), 'Usage: node scripts/prov4d3-real-m2m.mjs withdraw|revoke');
  check(process.argv.length === 3 || (resume && (process.argv.length === 4 || (process.argv.length === 6 && process.argv[4] === '--payment-reference'))), 'Invalid arguments');
  const suppliedReference = process.argv.length === 6 ? process.argv[5].trim() : undefined;
  if (suppliedReference !== undefined) check(/^PAY-[0-9A-HJKMNP-TV-Z]{26}$/.test(suppliedReference), 'Invalid payment reference argument');
  check(process.stdin.isTTY && process.stdout.isTTY && !process.env.CI, 'Interactive local terminal required');
  const ui = origin(process.env.PROV4D3_UI || 'http://127.0.0.1:4201');
  const kc = origin(process.env.PROV4D3_KEYCLOAK || 'http://localhost:8180');
  const realm = process.env.PROV4D3_REALM || 'sixpay-m2m-local';
  const audience = process.env.PROV4D3_AUDIENCE || 'sixpay-api';
  check(/^[A-Za-z0-9._-]+$/.test(realm), 'Invalid laboratory realm');
  const issuer = `${kc}/realms/${realm}`;
  terminal = openTerminal();
  const client = resume
    ? (await terminal.question('Client ID existant : ')).trim()
    : `sixpay-m2m-prov4d3-${mode}-${randomUUID()}`;
  check(new RegExp(`^sixpay-m2m-prov4d3-${mode}-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$`).test(client), 'Invalid campaign client ID');
  console.log(`UI=${ui}; realm=${realm}; client=${client}`);
  check((await terminal.question('Confirmer laboratoire isole, backend et IAM prets, client de test: LAB-ONLY ? ')) === 'LAB-ONLY', 'Laboratory not confirmed');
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
  if (!resume) {
    const pre = await page.request.get(policyPath, { maxRedirects: 0 });
    check(pre.status() === 404, `New identity absence not confirmed; HTTP ${pre.status()}`);
  }

  async function clickResponse(path, method, button) {
    const waiting = page.waitForResponse((response) =>
      new URL(response.url()).origin === ui && new URL(response.url()).pathname === path &&
      response.request().method() === method, { timeout: 45000 });
    const [response] = await Promise.all([waiting, button.click()]);
    lastHttp = response.status();
    console.log(`${stage}: ${method} HTTP ${lastHttp}`);
    check(lastHttp === 200, `HTTP ${lastHttp} at ${stage}`);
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
    lastHttp = response.status;
    console.log(`Keycloak: HTTP ${lastHttp}`);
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
    lastHttp = response.status;
    console.log(`Payment: HTTP ${lastHttp}; expected ${status}`);
    check(lastHttp === status, `Payment HTTP ${lastHttp}; expected ${status}`);
    if (status === 200) check((await response.json()).paymentReference === reference, 'Payment reference mismatch');
    console.log(`Payment: HTTP ${status}`);
  }

  let version;
  if (resume) {
    stage = 'resume policy version 1';
    version = await readPolicy(scopes, 1);
    console.log('RESUME: prior provisioning/activation/grant not replayed; policy v1 verified.');
    stage = 'resume secret';
    secret = await askSecret();
    check(secret && !/\s/.test(secret), 'Laboratory secret required');
  } else {
    await lifecycle('Provisionner', `${ROOT}/m2m-provisioning`, false);
    stage = 'secret and disabled issuance';
    secret = await askSecret();
    check(secret && !/\s/.test(secret), 'Laboratory secret required');
    await token('', true);
    await lifecycle('Activer', `${ROOT}/m2m-lifecycle/activations`, true);
    const v0 = await readPolicy([], 0);
    stage = 'initial token without payment.read';
    await token('');
    version = await replace(scopes, v0);
    console.log(`Create a laboratory payment with client ${client}, using the approved partner workflow and payment.initiate.`);
  }
  stage = 'payment reference input';
  // Explicit terminal output for non-secret input, including after masked secret entry.
  const reference = suppliedReference ?? (await terminal.question('Reference du paiement cree par ce client (PAY-...) : ')).trim();
  // Never echo arbitrary invalid input: it could be a misplaced secret.
  console.log(`Reference recue : ${reference.length} caracteres`);
  check(/^PAY-[0-9A-HJKMNP-TV-Z]{26}$/.test(reference), 'Invalid payment reference (expected PAY- followed by 26 allowed characters)');
  console.log(`Reference saisie : ${reference}`);
  check((await terminal.question('Confirmer cette reference de test : OUI ? ')) === 'OUI', 'Payment reference not confirmed');
  stage = 'A10 token without payment.read';
  const unscoped = await token('');
  stage = 'A10 payment without payment.read';
  await payment(reference, unscoped, 403);
  stage = 'A11 authorized token';
  const authorized = await token('payment.read');
  stage = 'A11 authorized payment';
  await payment(reference, authorized, 200);
  stage = 'final operator confirmation';
  check((await terminal.question('Confirmer mutation finale sur ce client de test uniquement: FINAL ? ')) === 'FINAL', 'Final mutation not authorized');
  // Recheck policy and mint a fresh authorized JWT before mutation, so the same
  // still-valid credential can be tested on both sides of the withdrawal.
  await readPolicy(scopes, version);
  stage = 'fresh authorized token before mutation';
  const proof = await token('payment.read');
  await payment(reference, proof, 200);
  if (mode === 'withdraw') {
    await replace(['payment.initiate'], version);
    stage = 'same JWT after withdrawal';
    await payment(reference, proof, 403);
    await lifecycle('Révoquer', `${ROOT}/m2m-lifecycle/revocations`, false);
  } else {
    await lifecycle('Révoquer', `${ROOT}/m2m-lifecycle/revocations`, false);
    stage = 'same JWT after revocation';
    await payment(reference, proof, 403);
  }
  stage = 'disabled issuance after revocation';
  await token('', true);
  console.log(`PASS automated subset ${mode}; client=${client}. Independent IAM/DB and negative ADMIN/CSRF evidence still required.`);
}

try {
  await run();
} catch {
  // Never print exceptions from HTTP/browser APIs: they can contain credentials.
  console.error(`STOP at ${stage}: ${diagnostic}. Last observed HTTP=${lastHttp ?? "none"}. No retry or compensation. Preserve correlation evidence and reconcile before any new command.`);
  process.exitCode = 1;
} finally {
  secret = undefined;
  terminal?.close();
  await browser?.close();
}
