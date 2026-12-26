package com.sixpay.payment.domain.model.financial;

import com.sixpay.payment.domain.model.evidence.EvidenceFingerprint;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/** Domain-separated canonical fingerprint of the frozen logical v2 financial request. */
public final class FinancialSnapshotV2Fingerprint {
    private FinancialSnapshotV2Fingerprint() { }

    public static EvidenceFingerprint from(PaymentFinancialEventSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "Financial snapshot");
        if (!PaymentFinancialEventSnapshot.MULTI_ENTRY_VERSION.equals(snapshot.snapshotVersion())
                || snapshot.status() != FinancialSnapshotStatus.FINALIZED) {
            throw new IllegalArgumentException("Finalized v2 financial snapshot required");
        }
        var canonical = new StringBuilder();
        append(canonical, "T0-SNAPSHOT-v2", snapshot.publicPaymentReference().value(),
                snapshot.financialInstitutionCode().value(), snapshot.debtorAccountReference(),
                snapshot.creditorAccountReference(), number(snapshot.requestedAmount().amount()),
                snapshot.requestedAmount().currency().getCurrencyCode());
        var event = snapshot.bankingDetails();
        append(canonical, event == null ? null : "event");
        if (event != null) {
            append(canonical, event.operationCode(), event.nature(), event.technicalUser(),
                    number(event.debitAmount()), number(event.creditAmount()),
                    event.eventLabel(), event.originBranch());
        }
        append(canonical, Integer.toString(snapshot.entries().size()));
        for (var entry : snapshot.entries()) {
            append(canonical, Integer.toString(entry.sequence()), entry.direction().name(),
                    entry.accountReference(), number(entry.amount().amount()),
                    entry.amount().currency().getCurrencyCode());
            var details = entry.bankingDetails();
            append(canonical, details == null ? null : "entry");
            if (details != null) {
                append(canonical, details.age(), details.cha(), details.ncp(), details.suf(),
                        details.clc(), details.ope(), details.mvti(), details.uti(), details.lib(),
                        details.exo(), details.pie(), details.agsa(), details.agde(), details.devc(),
                        number(details.mctv()), details.nat(), details.dva() == null
                                ? null : details.dva().toString());
            }
        }
        // Outcome fields (EVE, DCO, DOU, ETA), generated IDs and timestamps are not request facts.
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            return EvidenceFingerprint.of("v1:sha256:" + HexFormat.of().formatHex(
                    digest.digest(canonical.toString().getBytes(StandardCharsets.UTF_8))));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String number(java.math.BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    // Unambiguous null markers and length-prefixed fields, including embedded separators.
    private static void append(StringBuilder canonical, String... fields) {
        for (String field : fields) {
            if (field == null) {
                canonical.append("-1:");
            } else {
                canonical.append(field.length()).append(':').append(field);
            }
        }
    }
}
