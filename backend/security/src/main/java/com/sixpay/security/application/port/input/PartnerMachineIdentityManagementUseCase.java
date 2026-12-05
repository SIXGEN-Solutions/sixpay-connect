package com.sixpay.security.application.port.input;

import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import java.util.Optional;

/** Invoked only by trusted administrative orchestration, never by an M2M principal. */
public interface PartnerMachineIdentityManagementUseCase {
    PartnerMachineIdentityAdministrationView createDisabled(String machineSubject,
            String partnerIdentifier, String correlationId);
    Optional<PartnerMachineIdentityAdministrationView> findAdministrative(String machineSubject);
    PartnerMachineIdentityAdministrationView disable(String machineSubject, String correlationId);
    PartnerMachineIdentityAdministrationView enable(String machineSubject, String partnerIdentifier, String correlationId);
    PartnerMachineIdentityAdministrationView emergencyRevoke(String machineSubject, String partnerIdentifier, String correlationId);
    boolean isEmergencyRevoked(String machineSubject);
}
