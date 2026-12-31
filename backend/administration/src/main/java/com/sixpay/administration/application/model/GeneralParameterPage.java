package com.sixpay.administration.application.model;

import java.util.List;

public record GeneralParameterPage<T>(
        List<T> content, long totalElements, int totalPages, int number, int size
) {
    public GeneralParameterPage {
        content = List.copyOf(content);
    }
}
