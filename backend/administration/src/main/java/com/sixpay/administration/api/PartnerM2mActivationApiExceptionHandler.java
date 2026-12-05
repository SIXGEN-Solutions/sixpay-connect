package com.sixpay.administration.api;

import com.sixpay.administration.infrastructure.keycloak.KeycloakM2mAdminException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {PartnerM2mActivationController.class,
        PartnerM2mRecoveryCompletionController.class,
        PartnerM2mEmergencyRevocationController.class,
        PartnerM2mSecretRotationController.class})
public class PartnerM2mActivationApiExceptionHandler {
    @ExceptionHandler({MethodArgumentNotValidException.class, ConstraintViolationException.class,
            IllegalArgumentException.class})
    ProblemDetail badRequest(Exception ignored) { return problem(HttpStatus.BAD_REQUEST, "Invalid activation request"); }
    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail forbidden(Exception ignored) { return problem(HttpStatus.FORBIDDEN, "Administration access denied"); }
    @ExceptionHandler(KeycloakM2mAdminException.class)
    ProblemDetail keycloak(KeycloakM2mAdminException error) {
        return switch (error.category()) {
            case CONFLICT -> problem(HttpStatus.CONFLICT, "Activation eligibility conflict");
            case UNKNOWN_OUTCOME -> problem(HttpStatus.SERVICE_UNAVAILABLE, "Activation requires reconciliation");
            default -> problem(HttpStatus.BAD_GATEWAY, "Identity provider unavailable");
        };
    }
    @ExceptionHandler(com.sixpay.administration.application.service.M2mEmergencyRevocationConflictException.class)
    ProblemDetail conflict(Exception ignored) { return problem(HttpStatus.CONFLICT, "M2M lifecycle conflict"); }
    @ExceptionHandler(com.sixpay.administration.application.service.M2mSecretRotationConflictException.class)
    ProblemDetail rotationConflict(Exception ignored) {
        return problem(HttpStatus.CONFLICT, "M2M rotation conflict");
    }
    @ExceptionHandler(com.sixpay.administration.application.service.M2mSecretRotationUnresolvedException.class)
    ProblemDetail rotationUnresolved(Exception ignored) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "M2M rotation requires reconciliation");
    }
    @ExceptionHandler(IllegalStateException.class)
    ProblemDetail unresolved(Exception ignored) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Activation not confirmed");
    }
    private static ProblemDetail problem(HttpStatus status, String message) {
        var detail = ProblemDetail.forStatusAndDetail(status, message);
        detail.setTitle(message);
        return detail;
    }
}
