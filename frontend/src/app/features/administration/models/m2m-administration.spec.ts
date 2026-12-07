import { editablePolicy, M2mPolicy, sameScopes } from './m2m-administration';

describe('M2M entitlement policy', () => {
  const policy: M2mPolicy = {
    clientId: 'lab-client',
    partnerIdentifier: 'PARTNER-01',
    desiredScopes: ['payment.read'],
    effectiveScopes: ['payment.read'],
    version: 1,
    projectionStatus: 'CONFIRMED',
  };

  it('accepts a confirmed policy and an empty confirmed set', () => {
    expect(editablePolicy(policy)).toBe(true);
    expect(editablePolicy({ ...policy, desiredScopes: [], effectiveScopes: [] })).toBe(true);
  });

  it('rejects uncertain, divergent, unknown and unsafe versions', () => {
    expect(editablePolicy({ ...policy, projectionStatus: 'PENDING' })).toBe(false);
    expect(editablePolicy({ ...policy, projectionStatus: 'UNKNOWN' })).toBe(false);
    expect(editablePolicy({ ...policy, projectionStatus: 'DRIFT' })).toBe(false);
    expect(editablePolicy({ ...policy, effectiveScopes: [] })).toBe(false);
    expect(editablePolicy({ ...policy, version: Number.MAX_SAFE_INTEGER })).toBe(false);
    expect(editablePolicy({ ...policy, desiredScopes: ['other'], effectiveScopes: ['other'] })).toBe(
      false,
    );
  });

  it('compares sets without order and rejects duplicates', () => {
    expect(sameScopes(['a', 'b'], ['b', 'a'])).toBe(true);
    expect(sameScopes(['a', 'a'], ['a', 'b'])).toBe(false);
  });
});
