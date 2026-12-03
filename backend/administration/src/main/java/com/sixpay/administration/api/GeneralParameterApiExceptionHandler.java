package com.sixpay.administration.api;

import com.sixpay.administration.application.service.GeneralParameterManagementService.GeneralParameterConflictException;
import com.sixpay.administration.application.service.GeneralParameterManagementService.GeneralParameterMissingException;
import com.sixpay.administration.application.service.GeneralParameterManagementService.GeneralParameterHistoryMissingException;
import com.sixpay.administration.application.service.GeneralParameterManagementService.GeneralParameterStaleException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = GeneralParameterManagementController.class)
public class GeneralParameterApiExceptionHandler {
    @ExceptionHandler(GeneralParameterMissingException.class)
    ProblemDetail missing(GeneralParameterMissingException ex) {
        return detail(HttpStatus.NOT_FOUND, "GENERAL_PARAMETER_NOT_FOUND", ex.getMessage());
    }

    @ExceptionHandler(GeneralParameterHistoryMissingException.class)
    ProblemDetail historyMissing(GeneralParameterHistoryMissingException ex) {
        return detail(HttpStatus.NOT_FOUND, "GENERAL_PARAMETER_HISTORY_NOT_FOUND", ex.getMessage());
    }

    @ExceptionHandler(GeneralParameterStaleException.class)
    ProblemDetail stale(GeneralParameterStaleException ex) {
        return detail(HttpStatus.CONFLICT, "GENERAL_PARAMETER_STALE", ex.getMessage());
    }

    @ExceptionHandler({GeneralParameterConflictException.class, DataIntegrityViolationException.class})
    ProblemDetail conflict(Exception ex) {
        return detail(HttpStatus.CONFLICT, "GENERAL_PARAMETER_CONFLICT", "General parameter conflict");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalid(IllegalArgumentException ex) {
        return detail(HttpStatus.BAD_REQUEST, "GENERAL_PARAMETER_INVALID", ex.getMessage());
    }

    private static ProblemDetail detail(HttpStatus status, String code, String message) {
        ProblemDetail detail = ProblemDetail.forStatus(status);
        detail.setTitle(status.getReasonPhrase());
        detail.setDetail(message);
        detail.setProperty("code", code);
        return detail;
    }
}
