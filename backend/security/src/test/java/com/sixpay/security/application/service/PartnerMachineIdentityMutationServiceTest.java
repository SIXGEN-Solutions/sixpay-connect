package com.sixpay.security.application.service;

import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.output.PartnerMachineIdentityManagementPort;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.domain.administration.SecurityAuditEvent;
import com.sixpay.security.domain.administration.SecurityAuditEventType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PartnerMachineIdentityMutationServiceTest {
    PartnerMachineIdentityManagementPort port=mock(PartnerMachineIdentityManagementPort.class);
    SecurityAuditPort audit=mock(SecurityAuditPort.class);
    PartnerMachineIdentityMutationService service=new PartnerMachineIdentityMutationService(port,audit);

    @Test void createWritesAudit() {
        var view = row(false);
        when(port.insertDisabled("client-a","PARTNER_A")).thenReturn(view);
        service.createDisabled("client-a", "PARTNER_A", "human", "corr-a");
        var capture=ArgumentCaptor.forClass(SecurityAuditEvent.class);
        verify(audit).record(capture.capture());
        assertThat(capture.getValue().eventType()).isEqualTo(SecurityAuditEventType.M2M_LINK_CREATED);
        assertThat(capture.getValue().machineSubject()).isEqualTo("client-a");
        assertThat(capture.getValue().outcome()).isEqualTo("CREATED");
    }
    @Test void disablingAlreadyDisabledIsNoop() {
        when(port.findForUpdate("client-a")).thenReturn(Optional.of(row(false)));
        service.disable("client-a","human","corr-a");
        verify(port,never()).disable(anyString());
        verifyNoInteractions(audit);
    }
    @Test void disableWritesAuditWhenTransitionOccurs() {
        when(port.findForUpdate("client-a")).thenReturn(Optional.of(row(true)));
        when(port.disable("client-a")).thenReturn(row(false));
        service.disable("client-a","human","corr-a");
        verify(audit).record(argThat(e->e.eventType()==SecurityAuditEventType.M2M_LINK_DISABLED));
    }
    private static PartnerMachineIdentityAdministrationView row(boolean enabled) {
        return new PartnerMachineIdentityAdministrationView(UUID.randomUUID(),"client-a","PARTNER_A",enabled,Instant.EPOCH,Instant.EPOCH);
    }
}
