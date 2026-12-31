package com.sixpay.security.application.port.input;

import jakarta.servlet.http.HttpServletRequest;

/** Public security boundary: only the approved session chain can establish this marker. */
public interface RevocationReconciliationHttpBoundary {
    public static final String PATH = "/internal/api/v1/administration/m2m-lifecycle/revocations/reconciliations";
    public static boolean matches(HttpServletRequest request) {
        String path = request.getContextPath() + PATH;
        String uri = request.getRequestURI();
        if ("POST".equals(request.getMethod())) return path.equals(uri);
        return "GET".equals(request.getMethod()) && (path.equals(uri)
                || (uri.startsWith(path + "/") && !uri.substring(path.length()+1).contains("/")));
    }
    boolean isVerified(HttpServletRequest request);
}
