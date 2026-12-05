package com.sixpay.bootstrap.integration.partner;

import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.application.port.output.PartnerEligibilityPort;
import com.sixpay.security.application.port.output.PartnerMachineIdentityManagementPort;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.application.service.PartnerMachineIdentityManagementService;
import com.sixpay.security.application.service.PartnerMachineIdentityMutationService;
import com.sixpay.security.application.service.PartnerMachineIdentityRejectionAuditService;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Composition only; Security owns management logic and persistence. */
@Configuration(proxyBeanMethods = false)
public class PartnerMachineIdentityManagementWiringConfiguration {
    @Bean
    PartnerMachineIdentityMutationService partnerMachineIdentityMutationService(
            PartnerMachineIdentityManagementPort port, SecurityAuditPort audit) {
        return new PartnerMachineIdentityMutationService(port, audit);
    }
    @Bean
    PartnerMachineIdentityRejectionAuditService partnerMachineIdentityRejectionAuditService(SecurityAuditPort audit) {
        return new PartnerMachineIdentityRejectionAuditService(audit);
    }
    @Bean
    PartnerMachineIdentityManagementUseCase partnerMachineIdentityManagementUseCase(
            CurrentUserProvider users, PartnerEligibilityPort eligibility,
            PartnerMachineIdentityManagementPort port, PartnerMachineIdentityMutationService mutation,
            PartnerMachineIdentityRejectionAuditService rejection) {
        return new PartnerMachineIdentityManagementService(users, eligibility, port, mutation, rejection);
    }
}
