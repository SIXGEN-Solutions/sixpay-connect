package com.sixpay.security.application.service;

import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.output.PartnerMachineIdentityManagementPort;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.domain.administration.SecurityAuditEventType;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import java.util.UUID;
import static org.mockito.Mockito.*;

class PartnerMachineEmergencyRevocationTest {
    PartnerMachineIdentityManagementPort port = mock(PartnerMachineIdentityManagementPort.class);
    SecurityAuditPort audit = mock(SecurityAuditPort.class);
    PartnerMachineIdentityMutationService service = new PartnerMachineIdentityMutationService(port, audit);
    @Test void auditsEvenWhenPreviouslyDisabled() {
        var row = new PartnerMachineIdentityAdministrationView(UUID.randomUUID(),"machine-1","PARTNER-1",false,null,null);
        when(port.findForUpdate("machine-1")).thenReturn(Optional.of(row));
        when(port.emergencyRevoke("machine-1")).thenReturn(row);
        service.emergencyRevoke("machine-1", "PARTNER-1", "admin", "corr");
        verify(audit).record(argThat(e -> e.eventType() == SecurityAuditEventType.M2M_LINK_DISABLED
                && "REVOKED".equals(e.outcome())));
    }
}
