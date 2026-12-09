package com.sixpay.security.authentication;

import com.sixpay.security.application.port.input.RevocationReconciliationHttpBoundary;
import jakarta.servlet.http.HttpServletRequest;

/** Internal marker. Only Security code in this package may establish or clear it. */
final class RevocationReconciliationMarker implements RevocationReconciliationHttpBoundary {
    private static final String ATTRIBUTE = RevocationReconciliationMarker.class.getName();
    private static final Object VERIFIED = new Object();

    @Override public boolean isVerified(HttpServletRequest request) {
        return RevocationReconciliationHttpBoundary.matches(request)
                && request.getAttribute(ATTRIBUTE) == VERIFIED;
    }

    static void mark(HttpServletRequest request) {
        request.setAttribute(ATTRIBUTE, VERIFIED);
    }

    static void clear(HttpServletRequest request) {
        request.removeAttribute(ATTRIBUTE);
    }
}
