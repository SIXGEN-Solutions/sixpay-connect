package com.sixpay.security.authentication;

import com.sixpay.security.application.port.input.RevocationReconciliationHttpBoundary;
import jakarta.servlet.http.HttpServletRequest;

/** Internal marker. Only Security code in this package may establish or clear it. */
final class RevocationReconciliationMarker implements RevocationReconciliationHttpBoundary {
    private static final String ATTRIBUTE = RevocationReconciliationMarker.class.getName();
    private record Verified(String method, String uri) {}

    @Override public boolean isVerified(HttpServletRequest request) {
        return RevocationReconciliationHttpBoundary.matches(request)
                && request.getAttribute(ATTRIBUTE) instanceof Verified marker
                && marker.method().equals(request.getMethod()) && marker.uri().equals(request.getRequestURI());
    }

    static void mark(HttpServletRequest request) {
        request.setAttribute(ATTRIBUTE, new Verified(request.getMethod(), request.getRequestURI()));
    }

    static void clear(HttpServletRequest request) {
        request.removeAttribute(ATTRIBUTE);
    }
}
