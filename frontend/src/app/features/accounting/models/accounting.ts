export type AccountingBatchStatus = 'COMPLETED' | 'NOT_COMPLETED';

export interface AccountingBatchSummary {
  readonly batchId: string;
  readonly businessDate: string;
  readonly financialInstitutionCode: string;
  readonly status: AccountingBatchStatus;
  readonly itemCount: number;
  readonly createdAt: Date;
}

export interface AccountingBatchEntry {
  readonly entrySnapshotId: string;
  readonly sequence: number;
  readonly direction: 'DEBIT' | 'CREDIT';
  readonly maskedAccount: string;
  readonly accountReference?: string | null;
  readonly amount: number;
  readonly currency: string;
}

export interface AccountingBatchItem {
  readonly financialSnapshotId?: string | null;
  readonly financialSnapshotVersion?: string | null;
  readonly entries?: readonly AccountingBatchEntry[] | null;
  readonly paymentId: string;
  readonly publicPaymentReference: string;
  readonly partnerId: string;
  readonly amount: number;
  readonly currency: string;
  readonly paymentOccurredAt: Date;
  readonly paymentBusinessDate: string;
  readonly bankPostingReference: string | null;
  readonly tresorPayStatus: string;
  readonly tresorPayStatusCheckedAt: Date;
  readonly status: string;
}

export interface AccountingBatchDetail extends AccountingBatchSummary {
  readonly idempotencyKey: string;
  readonly items: readonly AccountingBatchItem[];
}
