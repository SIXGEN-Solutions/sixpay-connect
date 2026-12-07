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
