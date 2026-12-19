package com.sixpay.administration.application.port.output;

import java.time.Instant;
import com.sixpay.administration.domain.model.GeneralParameter;
import com.sixpay.administration.application.model.GeneralParameterPage;
import com.sixpay.administration.domain.model.GeneralParameterChange;
import java.util.Optional;

public interface GeneralParameterManagementPort {
    GeneralParameterPage<GeneralParameter> search(String query, int page, int size);
    Optional<GeneralParameter> find(String code);
    Optional<GeneralParameter> findForUpdate(String code);
    void insert(GeneralParameter value);
    void replace(GeneralParameter value);
    void appendHistory(GeneralParameterChange change);
    Optional<GeneralParameterChange> findHistory(java.util.UUID historyId);
    GeneralParameterPage<GeneralParameterChange> history(String code, int page, int size);
    GeneralParameterPage<GeneralParameterChange> globalHistory(String code, String actor, String operation, Instant from, Instant to, int page, int size);
}
