package com.sixpay.security.application.port.output;

import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import java.util.Optional;

public interface PartnerMachineIdentityManagementPort {
    Optional<PartnerMachineIdentityAdministrationView> find(String machineSubject);
    Optional<PartnerMachineIdentityAdministrationView> findForUpdate(String machineSubject);
    PartnerMachineIdentityAdministrationView insertDisabled(String machineSubject, String partnerIdentifier);
    PartnerMachineIdentityAdministrationView disable(String machineSubject);
    PartnerMachineIdentityAdministrationView enable(String machineSubject);
    PartnerMachineIdentityAdministrationView emergencyRevoke(String machineSubject);
    boolean isEmergencyRevoked(String machineSubject);
}
