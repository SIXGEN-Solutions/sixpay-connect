package com.sixpay.administration.application.port.input;

import java.time.Instant;
import com.sixpay.administration.domain.model.GeneralParameter;
import com.sixpay.administration.application.model.GeneralParameterPage;
import com.sixpay.administration.domain.model.GeneralParameterChange;

public interface GeneralParameterManagementUseCase {
    GeneralParameterPage<GeneralParameter> search(String query, int page, int size);
    GeneralParameter get(String code);
    GeneralParameter create(String code, String value, String description, String reason, String actor);
    GeneralParameter update(String code, String value, String description, String reason, String actor);
    GeneralParameter restore(String code, java.util.UUID targetHistoryId,
            String expectedCurrentValue, String expectedCurrentDescription,
            String reason, String actor);
    GeneralParameterPage<GeneralParameterChange> history(String code, int page, int size);
    GeneralParameterPage<GeneralParameterChange> globalHistory(String code, String actor, String operation, Instant from, Instant to, int page, int size);
}
