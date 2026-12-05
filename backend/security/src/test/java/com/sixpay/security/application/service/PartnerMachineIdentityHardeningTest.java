package com.sixpay.security.application.service;

import com.sixpay.security.application.exception.PartnerMachineIdentityNotFoundException;
import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.output.PartnerMachineIdentityManagementPort;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.domain.administration.SecurityAuditEventType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Additional focused service checks; real transaction proofs are in bootstrap IT. */
class PartnerMachineIdentityHardeningTest {
    private final PartnerMachineIdentityManagementPort port = mock(PartnerMachineIdentityManagementPort.class);
    private final SecurityAuditPort audit = mock(SecurityAuditPort.class);
    private final PartnerMachineIdentityMutationService service = new PartnerMachineIdentityMutationService(port, audit);

    @Test
    void missingLinkCannotBeDisabledAndDoesNotProduceSuccessAudit() {
        when(port.findForUpdate("unknown-machine")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.disable("unknown-machine", "admin", "corr-missing"))
                .isInstanceOf(PartnerMachineIdentityNotFoundException.class);
        verify(port, never()).disable(any());
        verifyNoInteractions(audit);
    }

    @Test
    void mutationPropagatesAuditWriteFailure() {
        var created = view("machine-fail", "PARTNER", false);
        when(port.insertDisabled("machine-fail", "PARTNER")).thenReturn(created);
        doThrow(new IllegalStateException("simulated audit failure")).when(audit).record(any());
        assertThatThrownBy(() -> service.createDisabled("machine-fail", "PARTNER", "admin", "corr-fail"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("simulated audit failure");
        verify(port).insertDisabled("machine-fail", "PARTNER");
    }

    @Test
    void disablingEnabledAssociationEmitsExactTargetAndCorrelation() {
        when(port.findForUpdate("machine-live")).thenReturn(Optional.of(view("machine-live", "PARTNER", true)));
        when(port.disable("machine-live")).thenReturn(view("machine-live", "PARTNER", false));
        service.disable("machine-live", "admin", "corr-disable");
        var capture = org.mockito.ArgumentCaptor.forClass(com.sixpay.security.domain.administration.SecurityAuditEvent.class);
        verify(audit).record(capture.capture());
        assertThat(capture.getValue().eventType()).isEqualTo(SecurityAuditEventType.M2M_LINK_DISABLED);
        assertThat(capture.getValue().machineSubject()).isEqualTo("machine-live");
        assertThat(capture.getValue().partnerIdentifier()).isEqualTo("PARTNER");
        assertThat(capture.getValue().correlationId()).isEqualTo("corr-disable");
    }

    private static PartnerMachineIdentityAdministrationView view(String subject, String partner, boolean enabled) {
        return new PartnerMachineIdentityAdministrationView(
                UUID.randomUUID(), subject, partner, enabled, Instant.EPOCH, Instant.EPOCH);
    }
}
