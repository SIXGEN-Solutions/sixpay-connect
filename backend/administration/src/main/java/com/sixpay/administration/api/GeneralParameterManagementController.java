package com.sixpay.administration.api;

import java.time.Instant;
import com.sixpay.administration.api.dto.GeneralParameterCreateRequest;
import com.sixpay.administration.api.dto.GeneralParameterUpdateRequest;
import com.sixpay.administration.api.dto.GeneralParameterRestoreRequest;
import com.sixpay.administration.application.port.input.GeneralParameterManagementUseCase;
import com.sixpay.administration.domain.model.GeneralParameter;
import com.sixpay.administration.application.model.GeneralParameterPage;
import com.sixpay.administration.domain.model.GeneralParameterChange;
import com.sixpay.security.authentication.CurrentUserProvider;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/internal/api/v1/administration/general-parameters")
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "General Parameters", description = "ADMIN-only general parameter management and audit")
@Validated
public class GeneralParameterManagementController {
    private final GeneralParameterManagementUseCase useCase;
    private final CurrentUserProvider users;

    public GeneralParameterManagementController(GeneralParameterManagementUseCase useCase,
                                                CurrentUserProvider users) {
        this.useCase = useCase;
        this.users = users;
    }

    @GetMapping
    public GeneralParameterPage<GeneralParameter> search(@RequestParam(defaultValue = "") String search,
                                          @RequestParam(defaultValue = "0") @Min(0) int page,
                                          @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return useCase.search(search, page, size);
    }

    // Must precede the variable path; /history is a reserved static route.
    @GetMapping("/history")
    public GeneralParameterPage<GeneralParameterChange> globalHistory(@RequestParam(defaultValue = "") String code,
                                                       @RequestParam(defaultValue = "") String actor,
                                                       @RequestParam(defaultValue = "") String operation,
                                                       @RequestParam(required = false) Instant from,
                                                       @RequestParam(required = false) Instant to,
                                                       @RequestParam(defaultValue = "0") @Min(0) int page,
                                                       @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return useCase.globalHistory(code, actor, operation, from, to, page, size);
    }

    @GetMapping("/{typeCode:.+}")
    public GeneralParameter get(@PathVariable String typeCode) { return useCase.get(typeCode); }

    @PostMapping
    public ResponseEntity<GeneralParameter> create(@Valid @RequestBody GeneralParameterCreateRequest request) {
        GeneralParameter result = useCase.create(request.typeCode(), request.valeurCode(),
                request.description(), request.reason(), actor());
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    @PutMapping("/{typeCode:.+}")
    public GeneralParameter update(@PathVariable String typeCode,
                                   @Valid @RequestBody GeneralParameterUpdateRequest request) {
        return useCase.update(typeCode, request.valeurCode(), request.description(), request.reason(), actor());
    }

    @PostMapping("/{typeCode:.+}/restore")
    public GeneralParameter restore(@PathVariable String typeCode,
                                    @Valid @RequestBody GeneralParameterRestoreRequest request) {
        return useCase.restore(typeCode, request.targetHistoryId(), request.expectedCurrentValue(),
                request.expectedCurrentDescription(), request.reason(), actor());
    }

    @GetMapping("/{typeCode:.+}/history")
    public GeneralParameterPage<GeneralParameterChange> history(@PathVariable String typeCode,
                                                @RequestParam(defaultValue = "0") @Min(0) int page,
                                                @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return useCase.history(typeCode, page, size);
    }

    private String actor() { return users.requireCurrentUser().subject(); }
}
