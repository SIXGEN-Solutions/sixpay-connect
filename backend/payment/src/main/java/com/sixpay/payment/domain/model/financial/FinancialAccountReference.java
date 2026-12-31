package com.sixpay.payment.domain.model.financial;

/** Canonical internal banking reference. Preserve leading zeroes; never log the reference. */
public record FinancialAccountReference(String branch, String number, String key) {
    public FinancialAccountReference {
        if (!digits(branch) || !digits(number) || !digits(key)
                || branch.length() + number.length() + key.length() + 2 > 256) {
            throw new IllegalArgumentException("Invalid financial account reference");
        }
    }

    public static FinancialAccountReference parse(String reference) {
        if (reference == null) {
            throw new IllegalArgumentException("Missing financial account reference");
        }
        String[] parts = reference.split("-", -1);
        if (parts.length != 3) {
            throw new IllegalArgumentException("Invalid financial account reference");
        }
        return new FinancialAccountReference(parts[0], parts[1], parts[2]);
    }

    public String canonical() {
        return branch + "-" + number + "-" + key;
    }

    private static boolean digits(String value) {
        return value != null && value.matches("[0-9]+");
    }

    @Override
    public String toString() {
        return "[protected financial account]";
    }
}
