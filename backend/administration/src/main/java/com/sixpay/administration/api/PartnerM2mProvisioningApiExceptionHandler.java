package com.sixpay.administration.api;

import com.sixpay.administration.infrastructure.keycloak.KeycloakM2mAdminException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Sanitized responses: never echo Keycloak payloads, tokens, secrets or exceptions. */
@RestControllerAdvice(assignableTypes = PartnerM2mProvisioningController.class)
public class PartnerM2mProvisioningApiExceptionHandler {
    @ExceptionHandler({MethodArgumentNotValidException.class,
            ConstraintViolationException.class, IllegalArgumentException.class})
    ProblemDetail badRequest(Exception ignored) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid provisioning request");
    }

    @ExceptionHandler(AuthenticationCredentialsNotFoundException.class)
    ProblemDetail unauthenticated(Exception ignored) {
        return problem(HttpStatus.UNAUTHORIZED, "Authentication required");
    }

    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail forbidden(Exception ignored) {
        return problem(HttpStatus.FORBIDDEN, "Administration access denied");
    }

    @ExceptionHandler(KeycloakM2mAdminException.class)
    ProblemDetail provider(KeycloakM2mAdminException exception) {
        return switch (exception.category()) {
            case UNAUTHORIZED, FORBIDDEN -> problem(HttpStatus.BAD_GATEWAY,
                    "Identity provider authorization failure");
            case CONFLICT -> problem(HttpStatus.CONFLICT,
                    "Identity provider provisioning conflict");
            case UNKNOWN_OUTCOME -> problem(HttpStatus.SERVICE_UNAVAILABLE,
                    "Provisioning outcome requires reconciliation");
            case INVALID_CONFIGURATION, PROVIDER_FAILURE -> problem(HttpStatus.BAD_GATEWAY,
                    "Identity provider unavailable");
        };
    }

    @ExceptionHandler(IllegalStateException.class)
    ProblemDetail incomplete(Exception ignored) {
        // Existing application use case currently throws IllegalStateException for
        // both business preflight and partial failures. Never claim a clean 409.
        return problem(HttpStatus.SERVICE_UNAVAILABLE,
                "Provisioning not confirmed; check existing state before retry");
    }

    private static ProblemDetail problem(HttpStatus status, String title) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(status, title);
        detail.setTitle(title);
        return detail;
    }
}
