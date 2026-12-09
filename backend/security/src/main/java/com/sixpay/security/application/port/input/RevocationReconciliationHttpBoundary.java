package com.sixpay.security.application.port.input;

import jakarta.servlet.http.HttpServletRequest;

/** Public security boundary: only the approved session chain can establish this marker. */
public interface RevocationReconciliationHttpBoundary {
    public static final String PATH = "/internal/api/v1/administration/m2m-lifecycle/revocations/reconciliations";
    public static boolean matches(HttpServletRequest request) {
        return "POST".equals(request.getMethod()) && (request.getContextPath() + PATH).equals(request.getRequestURI());
    }
    boolean isVerified(HttpServletRequest request);
}
