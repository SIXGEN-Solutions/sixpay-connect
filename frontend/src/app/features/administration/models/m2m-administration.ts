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
