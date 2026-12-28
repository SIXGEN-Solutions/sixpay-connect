package com.sixpay.payment.application.port.output.banking;

import com.sixpay.common.context.CorrelationId;
import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.payment.domain.model.financial.FinancialAccountReference;

import java.util.Currency;
import java.util.List;

/** Read-only confirmation of exact account identity and currency; fail closed on any mismatch. */
public interface PaymentFinancialAccountVerificationPort {
    void verify(FinancialInstitutionCode institution, Currency currency,
                List<FinancialAccountReference> accounts, CorrelationId correlationId);

    /** Resolve a bank-confirmed complete reference from agency and NCP; never invent the key. */
    default FinancialAccountReference resolve(FinancialInstitutionCode institution, Currency currency,
                                              String branch, String accountNumber, CorrelationId correlationId) {
        throw new IllegalStateException("Financial bank account resolution unavailable");
    }
}
