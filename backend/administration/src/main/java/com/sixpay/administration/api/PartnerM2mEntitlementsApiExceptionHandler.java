package com.sixpay.administration.api;

import com.sixpay.administration.application.port.output.KeycloakM2mEntitlementProjectionPort.ProjectionException;
import com.sixpay.administration.application.service.M2mLifecycleGuard;
import com.sixpay.security.application.port.input.M2mEntitlementConflictException;
import com.sixpay.security.application.port.input.M2mEntitlementIdentityNotFoundException;
import com.sixpay.security.application.port.input.M2mEntitlementPartnerNotActiveException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = PartnerM2mEntitlementsController.class)
public class PartnerM2mEntitlementsApiExceptionHandler {
    @ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class})
    ProblemDetail invalid(Exception ignored) { return problem(HttpStatus.BAD_REQUEST, "Invalid entitlement request"); }
    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail denied(Exception ignored) { return problem(HttpStatus.FORBIDDEN, "Administration access denied"); }
    @ExceptionHandler(M2mEntitlementIdentityNotFoundException.class)
    ProblemDetail missing(Exception ignored) { return problem(HttpStatus.NOT_FOUND, "Machine identity not found"); }
    @ExceptionHandler({M2mEntitlementConflictException.class, M2mEntitlementPartnerNotActiveException.class, M2mLifecycleGuard.Conflict.class})
    ProblemDetail conflict(Exception ignored) { return problem(HttpStatus.CONFLICT, "Entitlement state conflict"); }
    @ExceptionHandler({ProjectionException.class, IllegalStateException.class, org.springframework.dao.DataAccessException.class, org.springframework.transaction.TransactionException.class})
    ProblemDetail unavailable(Exception ignored) { return problem(HttpStatus.SERVICE_UNAVAILABLE, "Entitlements unavailable or require reconciliation"); }
    private static ProblemDetail problem(HttpStatus status, String message) {
        return ProblemDetail.forStatusAndDetail(status, message);
    }
}
