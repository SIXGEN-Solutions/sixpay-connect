import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { M2mAdministrationApiClient } from './m2m-administration-api.client';
import { M2mOperation } from '../models/m2m-administration';

describe('M2mAdministrationApiClient', () => {
  let client: M2mAdministrationApiClient;
  let http: HttpTestingController;
  const command = { clientId: 'lab-client', partnerIdentifier: 'PARTNER-01', correlationId: 'corr' };

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    client = TestBed.inject(M2mAdministrationApiClient);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  const paths: Record<M2mOperation, string> = {
    provision: 'm2m-provisioning',
    activate: 'm2m-lifecycle/activations',
    revoke: 'm2m-lifecycle/revocations',
  };

  for (const operation of Object.keys(paths) as M2mOperation[]) {
    it(`uses the approved ${operation} command`, async () => {
      const response = firstValueFrom(client.execute(operation, command));
      const request = http.expectOne(`/internal/api/v1/administration/${paths[operation]}`);
      expect(request.request.method).toBe('POST');
      expect(request.request.body).toEqual(command);
      const enabled = operation === 'activate';
      request.flush({ ...command, keycloakEnabled: enabled, machineAssociationEnabled: enabled });
      await response;
    });
  }

  it('does not retry an uncertain mutation', async () => {
    const response = firstValueFrom(client.execute('activate', command));
    const assertion = expect(response).rejects.toMatchObject({ status: 503 });
    http.expectOne('/internal/api/v1/administration/m2m-lifecycle/activations').flush(null, {
      status: 503,
      statusText: 'Unavailable',
    });
    await assertion;
    http.expectNone('/internal/api/v1/administration/m2m-lifecycle/activations');
  });

  it('reads the Security policy', async () => {
    const response = firstValueFrom(client.policy('lab-client'));
    const request = http.expectOne('/internal/api/v1/administration/m2m-entitlements/lab-client');
    expect(request.request.method).toBe('GET');
    request.flush({
      clientId: 'lab-client',
      partnerIdentifier: 'PARTNER-01',
      desiredScopes: [],
      effectiveScopes: [],
      version: 0,
      projectionStatus: 'CONFIRMED',
    });
    await response;
  });

  it('replaces the complete set, including an empty set, without retry', async () => {
    const body = {
      partnerIdentifier: 'PARTNER-01',
      scopes: [],
      expectedVersion: 3,
      correlationId: 'corr',
      reason: 'Retrait explicite',
    };
    const response = firstValueFrom(client.replaceEntitlements('lab-client', body));
    const assertion = expect(response).rejects.toMatchObject({ status: 503 });
    const url = '/internal/api/v1/administration/m2m-entitlements/lab-client';
    const request = http.expectOne(url);
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toEqual(body);
    expect(request.request.headers.get('X-Correlation-ID')).toBe('corr');
    request.flush(null, { status: 503, statusText: 'Unavailable' });
    await assertion;
    http.expectNone(url);
  });
});
