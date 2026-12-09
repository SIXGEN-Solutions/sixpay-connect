package com.sixpay.security.application.port.input;

import jakarta.servlet.http.HttpServletRequest;

/** Public security boundary: only the approved session chain can establish this marker. */
public class RevocationReconciliationHttpBoundary {
    public static final String PATH = "/internal/api/v1/administration/m2m-lifecycle/revocations/reconciliations";
    private static final String ATTRIBUTE = RevocationReconciliationHttpBoundary.class.getName();
    private static final Object VERIFIED = new Object();
    private RevocationReconciliationHttpBoundary() {}
    public static boolean matches(HttpServletRequest request) {
        return "POST".equals(request.getMethod()) && (request.getContextPath() + PATH).equals(request.getRequestURI());
    }
    public static boolean isVerified(HttpServletRequest request) {
        return matches(request) && request.getAttribute(ATTRIBUTE) == VERIFIED;
    }
    public static void mark(HttpServletRequest request) { request.setAttribute(ATTRIBUTE, VERIFIED); }
    public static void clear(HttpServletRequest request) { request.removeAttribute(ATTRIBUTE); }
}
