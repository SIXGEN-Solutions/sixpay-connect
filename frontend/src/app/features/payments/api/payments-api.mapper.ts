import {
  PaymentDetailResponse,
  PaymentSearchPageResponse,
  PaymentSummaryResponse,
} from '../models/payments.response';
import { PaymentDetail, PaymentSearchPage, PaymentSummary } from '../models/payments';

export function mapPaymentSummaryResponse(response: PaymentSummaryResponse): PaymentSummary {
  return {
    paymentId: response.paymentId,
    paymentReference: response.paymentReference,
    tresorPayRequestId: response.tresorPayRequestId,
    observedCustomerId: response.observedCustomerId ?? null,
    financialInstitutionCode: response.financialInstitutionCode,
    debtorAccount: response.debtorAccount ? { ...response.debtorAccount } : null,
    amount: { ...response.amount },
    status: response.status,
    reasonCode: response.reasonCode ?? null,
    createdAt: new Date(response.createdAt),
    updatedAt: new Date(response.updatedAt),
    finalizedAt: response.finalizedAt ? new Date(response.finalizedAt) : null,
  };
}

export function mapPaymentSearchPageResponse(
  response: PaymentSearchPageResponse,
): PaymentSearchPage {
  return {
    items: response.items.map(mapPaymentSummaryResponse),
    size: response.size,
    hasMore: response.hasMore,
    nextCursor: response.nextCursor ?? null,
    snapshotAt: new Date(response.snapshotAt),
  };
}

export function mapPaymentDetailResponse(response: PaymentDetailResponse): PaymentDetail {
  return {
    ...mapPaymentSummaryResponse(response),
    correlationId: response.correlationId,
    aggregateVersion: response.aggregateVersion,
    financialDetails: response.financialDetails
      ? {
          snapshotId: response.financialDetails.snapshotId,
          principal: { ...response.financialDetails.principal },
          commission: { ...response.financialDetails.commission },
          tax: { ...response.financialDetails.tax },
          total: { ...response.financialDetails.total },
          commissionMode: response.financialDetails.commissionMode,
          commissionValue: response.financialDetails.commissionValue,
          taxRate: response.financialDetails.taxRate,
          ...(response.financialDetails.ledger ? {
            ledger: {
              snapshotVersion: response.financialDetails.ledger.snapshotVersion,
              operationCode: response.financialDetails.ledger.operationCode ?? null,
              originBranch: response.financialDetails.ledger.originBranch ?? null,
              bankEventNumber: response.financialDetails.ledger.bankEventNumber ?? null,
              accountingDate: response.financialDetails.ledger.accountingDate ?? null,
              operationDate: response.financialDetails.ledger.operationDate ?? null,
              debitTotal: response.financialDetails.ledger.debitTotal
                ? { ...response.financialDetails.ledger.debitTotal } : null,
              creditTotal: response.financialDetails.ledger.creditTotal
                ? { ...response.financialDetails.ledger.creditTotal } : null,
              entries: response.financialDetails.ledger.entries.map(entry => ({
                entrySnapshotId: entry.entrySnapshotId,
                sequence: entry.sequence,
                direction: entry.direction,
                agency: entry.agency ?? null,
                maskedAccount: entry.maskedAccount,
                ...(entry.accountReference != null ? { accountReference: entry.accountReference } : {}),
                amount: { ...entry.amount },
              })),
            },
          } : {}),
        }
      : null,
    bankingVerification: response.bankingVerification
      ? {
          verificationId: response.bankingVerification.verificationId,
          outcome: response.bankingVerification.outcome,
          reasonCodes: [...(response.bankingVerification.reasonCodes ?? [])],
          observedAt: new Date(response.bankingVerification.observedAt),
        }
      : null,
    posting: response.posting
      ? {
          bankPostingReference: response.posting.bankPostingReference ?? null,
          outcome: response.posting.outcome,
          observedAt: response.posting.observedAt ? new Date(response.posting.observedAt) : null,
        }
      : null,
    tfj: response.tfj
      ? {
          status: response.tfj.status,
          businessDate: response.tfj.businessDate ?? null,
          confirmedAt: response.tfj.confirmedAt ? new Date(response.tfj.confirmedAt) : null,
        }
      : null,
    notifications: response.notifications.map((notification) => ({
      type: notification.type,
      status: notification.status,
      eventId: notification.eventId ?? null,
      lastAttemptAt: notification.lastAttemptAt ? new Date(notification.lastAttemptAt) : null,
    })),
    reversal: response.reversal
      ? {
          status: response.reversal.status,
          reversalReference: response.reversal.reversalReference ?? null,
          observedAt: response.reversal.observedAt ? new Date(response.reversal.observedAt) : null,
        }
      : null,
  };
}
