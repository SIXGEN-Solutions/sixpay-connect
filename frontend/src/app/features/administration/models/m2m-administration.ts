export interface M2mCommand {
  readonly clientId: string;
  readonly partnerIdentifier: string;
  readonly correlationId: string;
}

export interface M2mResult {
  readonly clientId: string;
  readonly partnerIdentifier: string;
  readonly keycloakEnabled: boolean;
  readonly machineAssociationEnabled: boolean;
}

export type M2mOperation = 'provision' | 'activate' | 'revoke';

export interface M2mPolicy {
  readonly clientId: string;
  readonly partnerIdentifier: string;
  readonly desiredScopes: readonly string[];
  readonly effectiveScopes: readonly string[];
  readonly version: number;
  readonly projectionStatus: 'CONFIRMED' | 'PENDING' | 'UNKNOWN' | 'DRIFT';
}

export const M2M_SCOPES = [
  'payment.read',
  'payment.initiate',
  'payment.confirmation.read',
  'payment.confirmation.verify',
  'payment.confirmation.resend',
] as const;

export type M2mScope = (typeof M2M_SCOPES)[number];

export interface M2mReplaceEntitlementsRequest {
  readonly partnerIdentifier: string;
  readonly scopes: readonly M2mScope[];
  readonly expectedVersion: number;
  readonly correlationId: string;
  readonly reason: string;
}

export function sameScopes(left: readonly string[], right: readonly string[]): boolean {
  return (
    left.length === right.length &&
    new Set(left).size === left.length &&
    new Set(right).size === right.length &&
    left.every((scope) => right.includes(scope))
  );
}

export function editablePolicy(policy: M2mPolicy): boolean {
  return (
    policy.projectionStatus === 'CONFIRMED' &&
    Number.isSafeInteger(policy.version) &&
    policy.version >= 0 &&
    policy.version < Number.MAX_SAFE_INTEGER &&
    Array.isArray(policy.desiredScopes) &&
    Array.isArray(policy.effectiveScopes) &&
    sameScopes(policy.desiredScopes, policy.effectiveScopes) &&
    policy.desiredScopes.every((scope) => M2M_SCOPES.some((allowed) => allowed === scope))
  );
}

export interface M2mReconciliationOperation extends M2mCommand {
  readonly operationId: string;
  readonly revocationStatus: string;
  readonly lifecycleStatus: 'UNRESOLVED' | 'RECOVERY_IN_FLIGHT' | 'COMPLETED';
  readonly lifecycleVersion: number;
}

export interface M2mReconciliationPage {
  readonly items: readonly M2mReconciliationOperation[];
  readonly page: number;
  readonly size: number;
  readonly totalElements: number;
  readonly totalPages: number;
}

export interface M2mReconciliationDiagnostic {
  readonly operation: M2mReconciliationOperation;
  readonly machineAssociationEnabled: boolean;
  readonly emergencyRevoked: boolean;
  readonly revocationReserved: boolean;
  readonly providerObservation: 'ABSENT' | 'DISABLED' | 'ACTIVE' | 'UNKNOWN';
  readonly canReconcile: boolean;
}

export interface M2mReconciliationRequest extends M2mCommand {
  readonly expectedStatus: 'REMOTE_IN_FLIGHT';
  readonly expectedVersion: number;
}

export interface M2mReconciliationResult extends M2mCommand {
  readonly providerConfinement: 'ABSENT' | 'DISABLED';
  readonly machineAssociationEnabled: false;
  readonly emergencyRevoked: true;
  readonly revocationReserved: true;
  readonly revocationStatus: 'COMPLETED';
  readonly lifecycleStatus: 'COMPLETED';
  readonly lifecycleVersion: number;
}

export function reconciliationCommand(
  selected: M2mReconciliationOperation,
  diagnostic: M2mReconciliationDiagnostic,
): M2mReconciliationRequest | null {
  const op = diagnostic.operation;
  if (
    diagnostic.canReconcile !== true ||
    diagnostic.machineAssociationEnabled !== false ||
    diagnostic.emergencyRevoked !== true ||
    diagnostic.revocationReserved !== true ||
    (diagnostic.providerObservation !== 'ABSENT' &&
      diagnostic.providerObservation !== 'DISABLED') ||
    (op.lifecycleStatus !== 'UNRESOLVED' && op.lifecycleStatus !== 'RECOVERY_IN_FLIGHT') ||
    op.revocationStatus !== 'REMOTE_IN_FLIGHT' ||
    op.operationId !== selected.operationId ||
    op.clientId !== selected.clientId ||
    op.partnerIdentifier !== selected.partnerIdentifier ||
    op.correlationId !== selected.correlationId ||
    op.lifecycleStatus !== selected.lifecycleStatus ||
    op.revocationStatus !== selected.revocationStatus ||
    op.lifecycleVersion !== selected.lifecycleVersion ||
    !Number.isSafeInteger(op.lifecycleVersion) ||
    op.lifecycleVersion < 0 ||
    op.lifecycleVersion > Number.MAX_SAFE_INTEGER - 2
  ) {
    return null;
  }
  return {
    clientId: op.clientId,
    partnerIdentifier: op.partnerIdentifier,
    correlationId: op.correlationId,
    expectedStatus: 'REMOTE_IN_FLIGHT',
    expectedVersion: op.lifecycleVersion,
  };
}

export function confirmedReconciliation(
  command: M2mReconciliationRequest,
  result: M2mReconciliationResult,
): boolean {
  return (
    !!result &&
    result.clientId === command.clientId &&
    result.partnerIdentifier === command.partnerIdentifier &&
    result.correlationId === command.correlationId &&
    result.lifecycleVersion === command.expectedVersion + 2 &&
    result.lifecycleStatus === 'COMPLETED' &&
    result.revocationStatus === 'COMPLETED' &&
    result.machineAssociationEnabled === false &&
    result.emergencyRevoked === true &&
    result.revocationReserved === true &&
    (result.providerConfinement === 'ABSENT' || result.providerConfinement === 'DISABLED')
  );
}
