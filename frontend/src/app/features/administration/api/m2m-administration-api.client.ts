import { HttpClient, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import {
  M2mCommand,
  M2mOperation,
  M2mPolicy,
  M2mReplaceEntitlementsRequest,
  M2mResult,
  M2mReconciliationPage,
  M2mReconciliationDiagnostic,
  M2mReconciliationRequest,
  M2mReconciliationResult,
} from '../models/m2m-administration';

const ROOT = '/internal/api/v1/administration';
const RECONCILIATIONS = ROOT + '/m2m-lifecycle/revocations/reconciliations';
const PATHS: Record<M2mOperation, string> = {
  provision: '/m2m-provisioning',
  activate: '/m2m-lifecycle/activations',
  revoke: '/m2m-lifecycle/revocations',
};

@Injectable({ providedIn: 'root' })
export class M2mAdministrationApiClient {
  private readonly http = inject(HttpClient);

  execute(operation: M2mOperation, command: M2mCommand): Observable<M2mResult> {
    return this.http.post<M2mResult>(ROOT + PATHS[operation], command);
  }

  policy(clientId: string): Observable<M2mPolicy> {
    return this.http.get<M2mPolicy>(`${ROOT}/m2m-entitlements/${encodeURIComponent(clientId)}`);
  }

  replaceEntitlements(
    clientId: string,
    body: M2mReplaceEntitlementsRequest,
  ): Observable<M2mPolicy> {
    return this.http.put<M2mPolicy>(
      `${ROOT}/m2m-entitlements/${encodeURIComponent(clientId)}`,
      body,
      {
        headers: { 'X-Correlation-ID': body.correlationId },
      },
    );
  }

  listReconciliations(
    clientId: string,
    partnerIdentifier: string,
    page: number,
  ): Observable<M2mReconciliationPage> {
    let params = new HttpParams().set('page', page).set('size', 20);
    if (clientId) params = params.set('clientId', clientId);
    if (partnerIdentifier) params = params.set('partnerIdentifier', partnerIdentifier);
    return this.http.get<M2mReconciliationPage>(RECONCILIATIONS, { params });
  }

  diagnoseReconciliation(operationId: string): Observable<M2mReconciliationDiagnostic> {
    return this.http.get<M2mReconciliationDiagnostic>(
      `${RECONCILIATIONS}/${encodeURIComponent(operationId)}`,
    );
  }

  reconcile(body: M2mReconciliationRequest): Observable<M2mReconciliationResult> {
    return this.http.post<M2mReconciliationResult>(RECONCILIATIONS, body);
  }
}
