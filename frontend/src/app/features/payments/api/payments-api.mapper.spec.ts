import { mapPaymentDetailResponse, mapPaymentSearchPageResponse } from './payments-api.mapper';
import { PaymentDetailResponse, PaymentSearchPageResponse } from '../models/payments.response';

describe('payments-api.mapper', () => {
  const detail: PaymentDetailResponse = {
    paymentId: '7fa85f64-5717-4562-b3fc-2c963f66afa1',
    paymentReference: 'PAY-1',
    tresorPayRequestId: 'TP-1',
    observedCustomerId: null,
    financialInstitutionCode: 'LRB',
    amount: { amount: 1000, currency: 'XAF' },
    status: 'DEBIT_CONFIRMED',
    reasonCode: null,
    createdAt: '2026-08-08T10:00:00Z',
    updatedAt: '2026-08-08T10:00:01Z',
    finalizedAt: null,
    correlationId: 'e5e41af6-6f71-4cf2-a111-42837d1ea100',
    aggregateVersion: 4,
    bankingVerification: {
      verificationId: 'VER-1',
      outcome: 'VERIFIED',
      reasonCodes: [],
      observedAt: '2026-08-08T10:00:00.200Z',
    },
    posting: { outcome: 'DEBIT_CONFIRMED', observedAt: '2026-08-08T10:00:00.800Z' },
    tfj: { status: 'PENDING', businessDate: '2026-08-08', confirmedAt: null },
    notifications: [{ type: 'IMMEDIATE', status: 'DELIVERED', eventId: null, lastAttemptAt: null }],
    reversal: { status: 'NOT_REQUIRED', reversalReference: null, observedAt: null },
  };

  it('maps detail date-time values to Date objects', () => {
    const mapped = mapPaymentDetailResponse(detail);

    expect(mapped.createdAt).toBeInstanceOf(Date);
    expect(mapped.updatedAt).toBeInstanceOf(Date);
    expect(mapped.bankingVerification?.observedAt).toBeInstanceOf(Date);
    expect(mapped.posting?.observedAt).toBeInstanceOf(Date);
    expect(mapped.observedCustomerId).toBeNull();
  });

  it('preserves frozen amounts without recalculation and handles legacy detail', () => {
    expect(mapPaymentDetailResponse(detail).financialDetails).toBeNull();
    const financialDetails = {
      snapshotId: 'f3a85f64-5717-4562-b3fc-2c963f66afa1',
      principal: { amount: 1000, currency: 'XAF' },
      commission: { amount: 100, currency: 'XAF' },
      tax: { amount: 20, currency: 'XAF' },
      total: { amount: 1120, currency: 'XAF' },
      commissionMode: 'FIXED' as const,
      commissionValue: 100,
      taxRate: 20,
    };
    const mapped = mapPaymentDetailResponse({ ...detail, financialDetails });
    expect(mapped.financialDetails).toEqual(financialDetails);
    expect(mapped.amount.amount).toBe(1000);
  });

  it('preserves all frozen journal rows and supplied bank totals without reshaping', () => {
    const amount = { amount: 1000, currency: 'XAF' };
    const ledger = {
      snapshotVersion: 'v2', operationCode: '787', originBranch: '00001',
      bankEventNumber: '000012', accountingDate: '2026-10-19', operationDate: '2026-12-27',
      debitTotal: { amount: 3000, currency: 'XAF' }, creditTotal: { amount: 3000, currency: 'XAF' },
      entries: Array.from({ length: 6 }, (_, i) => ({
        entrySnapshotId: String(i), sequence: i + 1, direction: i % 2 ? 'CREDIT' as const : 'DEBIT' as const,
        agency: i % 2 ? '00002' : '00001', maskedAccount: '00001-****1111-**', amount,
      })),
    };
    const financialDetails = {
      snapshotId: 'f3a85f64-5717-4562-b3fc-2c963f66afa1',
      principal: amount, commission: amount, tax: amount, total: { amount: 3000, currency: 'XAF' },
      commissionMode: 'FIXED' as const, commissionValue: 1000, taxRate: 100, ledger,
    };
    expect(mapPaymentDetailResponse({ ...detail, financialDetails }).financialDetails?.ledger).toEqual(ledger);
    const authorized = { ...ledger, entries: ledger.entries.map((entry, i) => i === 0
      ? { ...entry, accountReference: '00001-123456789-01' } : entry) };
    const mapped = mapPaymentDetailResponse({ ...detail, financialDetails: { ...financialDetails, ledger: authorized } });
    expect(mapped.financialDetails?.ledger?.entries[0]?.accountReference).toBe('00001-123456789-01');
    expect(mapped.financialDetails?.ledger?.entries[1]?.accountReference).toBeUndefined();
  });

  it('maps cursor page metadata', () => {
    const page: PaymentSearchPageResponse = {
      items: [detail],
      size: 1,
      hasMore: true,
      nextCursor: '1',
      snapshotAt: '2026-08-08T10:01:00Z',
    };

    const mapped = mapPaymentSearchPageResponse(page);

    expect(mapped.items).toHaveLength(1);
    expect(mapped.hasMore).toBe(true);
    expect(mapped.nextCursor).toBe('1');
    expect(mapped.snapshotAt).toBeInstanceOf(Date);
  });
});
