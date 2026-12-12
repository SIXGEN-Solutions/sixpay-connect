import { expect, test } from '@playwright/test';

const partner = {
  id: 'f88166d1-39df-4900-bb31-1700d25c3bfa',
  partnerIdentifier: 'PARTNER-LAB',
  legalName: 'Partenaire laboratoire',
  technicalContactName: 'Operations',
  technicalContactEmail: 'ops@example.test',
  authorizedTransactionTypes: ['PAYMENT'],
  status: 'ACTIVE',
  createdAt: '2026-08-08T12:00:00Z',
  updatedAt: '2026-08-08T13:00:00Z',
  validationThresholds: [],
};

test('ADMIN uses the business identifier and stops after an uncertain activation', async ({
  page,
}) => {
  await page.route('**/api/v1/auth/me', (route) =>
    route.fulfill({
      json: {
        authenticated: true,
        subject: 'local-admin',
        username: 'admin',
        roles: ['ADMIN'],
        permissions: [],
        authenticationMethod: 'LOCAL',
        passwordChangeRequired: false,
      },
    }),
  );
  await page.route(/\/api\/v1\/partners\?.*$/, (route) =>
    route.fulfill({
      json: { items: [partner], page: 0, size: 20, totalElements: 1, totalPages: 1 },
    }),
  );
  await page.route(`**/api/v1/partners/${partner.id}`, (route) => route.fulfill({ json: partner }));
  await page.route('**/internal/api/v1/administration/m2m-provisioning', async (route) => {
    const body = route.request().postDataJSON();
    expect(body.partnerIdentifier).toBe(partner.partnerIdentifier);
    expect(body.clientId).toBe('lab-client');
    await route.fulfill({
      json: {
        clientId: body.clientId,
        partnerIdentifier: body.partnerIdentifier,
        keycloakEnabled: false,
        machineAssociationEnabled: false,
      },
    });
  });
  let activations = 0;
  await page.route('**/internal/api/v1/administration/m2m-lifecycle/activations', async (route) => {
    activations++;
    await route.fulfill({ status: 503, json: { status: 503 } });
  });
  await page.goto('/administration/m2m');
  await page.getByLabel('Partenaire existant').selectOption(partner.id);
  await page.getByLabel('Identifiant technique').fill('lab-client');
  await page.getByRole('button', { name: 'Provisionner' }).click();
  await page.getByRole('button', { name: 'Confirmer la commande' }).click();
  await expect(page.getByText('Confirmé par le backend', { exact: false })).toBeVisible();
  await page.getByRole('button', { name: 'Activer', exact: true }).click();
  await page.getByRole('button', { name: 'Confirmer la commande' }).click();
  await expect(page.getByText('Mutations bloquées', { exact: false })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Activer', exact: true })).toBeDisabled();
  expect(activations).toBe(1);
});

test('ADMIN diagnoses persisted revocations and cannot reconcile unqualified evidence', async ({
  page,
}) => {
  await page.route('**/api/v1/auth/me', (route) =>
    route.fulfill({
      json: {
        authenticated: true,
        subject: 'local-admin',
        username: 'admin',
        roles: ['ADMIN'],
        permissions: [],
        authenticationMethod: 'LOCAL',
        passwordChangeRequired: false,
      },
    }),
  );
  await page.route(/\/api\/v1\/partners\?.*$/, (route) =>
    route.fulfill({
      json: {
        items: [partner],
        page: 0,
        size: 20,
        totalElements: 1,
        totalPages: 1,
      },
    }),
  );
  const operation = {
    operationId: 'f88166d1-39df-4900-bb31-1700d25c3bfa',
    clientId: 'lab-revoked',
    partnerIdentifier: partner.partnerIdentifier,
    correlationId: 'historical-correlation',
    revocationStatus: 'REMOTE_IN_FLIGHT',
    lifecycleStatus: 'UNRESOLVED',
    lifecycleVersion: 2,
  };
  let mutations = 0;
  const endpoint = '**/internal/api/v1/administration/m2m-lifecycle/revocations/reconciliations';
  await page.route(`${endpoint}?*`, (route) => {
    expect(route.request().method()).toBe('GET');
    expect(new URL(route.request().url()).searchParams.get('clientId')).toBe(operation.clientId);
    return route.fulfill({
      json: { items: [operation], page: 0, size: 20, totalElements: 1, totalPages: 1 },
    });
  });
  await page.route(endpoint, (route) => {
    mutations++;
    return route.fulfill({ status: 503 });
  });
  await page.route(`${endpoint}/${operation.operationId}`, (route) =>
    route.fulfill({
      json: {
        operation,
        machineAssociationEnabled: false,
        emergencyRevoked: true,
        revocationReserved: true,
        providerObservation: 'UNKNOWN',
        canReconcile: false,
      },
    }),
  );
  await page.goto('/administration/m2m');
  await page.getByLabel('Filtre client technique').fill(operation.clientId);
  await page.getByRole('button', { name: 'Rechercher les révocations' }).click();
  await page.getByRole('button', { name: 'Diagnostiquer lab-revoked' }).click();
  await expect(page.getByText('historical-correlation', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Réconcilier la révocation' })).toBeDisabled();
  await expect(page.getByText('Réconciliation indisponible', { exact: false })).toBeVisible();
  expect(mutations).toBe(0);
});
