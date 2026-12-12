package com.sixpay.administration.api;

import com.sixpay.administration.application.port.input.RevocationReconciliationConflictException;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.ProofException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {PartnerM2mRevocationReconciliationController.class, PartnerM2mRevocationConsultationController.class})
public class PartnerM2mRevocationReconciliationApiExceptionHandler {
    @ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class, org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    ProblemDetail invalid(Exception ignored) { return problem(HttpStatus.BAD_REQUEST, "Invalid reconciliation request"); }
    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail denied(Exception ignored) { return problem(HttpStatus.FORBIDDEN, "Human ADMIN session required"); }
    @ExceptionHandler(RevocationReconciliationConflictException.class)
    ProblemDetail conflict(Exception ignored) { return problem(HttpStatus.CONFLICT, "Reconciliation conflict; inspect durable state"); }
    @ExceptionHandler(ProofException.class)
    ProblemDetail provider(ProofException ex) {
        return switch (ex.failure()) {
            case INVALID_TARGET, CONTRADICTORY_EVIDENCE -> conflict(ex);
            case PROVIDER_UNAUTHORIZED, PROVIDER_FORBIDDEN -> problem(HttpStatus.BAD_GATEWAY, "Provider authorization or configuration failure");
            case INDEPENDENT_EVIDENCE_UNAVAILABLE, PROVIDER_UNAVAILABLE -> unavailable(ex);
        };
    }
    @ExceptionHandler({IllegalStateException.class, org.springframework.dao.DataAccessException.class,
            org.springframework.transaction.TransactionException.class})
    ProblemDetail unavailable(Exception ignored) { return problem(HttpStatus.SERVICE_UNAVAILABLE, "Reconciliation unavailable or uncertain; inspect durable state before retry"); }
    private static ProblemDetail problem(HttpStatus status, String detail) { return ProblemDetail.forStatusAndDetail(status, detail); }
}
