package com.sixpay.bootstrap.integration.partner;

import com.sixpay.administration.application.port.input.PartnerM2mProvisioningUseCase;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.administration.application.port.output.PartnerProvisioningEligibilityPort;
import com.sixpay.administration.application.service.PartnerM2mProvisioningService;
import com.sixpay.administration.application.service.M2mLifecycleCoordinationService;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.application.port.output.PartnerEligibilityPort;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Composition only: workflow rules remain in Administration. */
@Configuration(proxyBeanMethods = false)
public class PartnerM2mProvisioningWiringConfiguration {
    @Bean
    @ConditionalOnProperty(prefix = "sixpay.administration.keycloak", name = "enabled", havingValue = "true")
    PartnerM2mProvisioningUseCase partnerM2mProvisioningUseCase(
            KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase identities,
            PartnerEligibilityPort eligibility,
            CurrentUserProvider users,
            M2mLifecycleCoordinationService coordination,
            M2mEntitlementManagementUseCase entitlements,
            @org.springframework.beans.factory.annotation.Value("${sixpay.administration.keycloak.audience:${SIXPAY_M2M_AUDIENCE:sixpay-api}}") String administrationAudience,
            @org.springframework.beans.factory.annotation.Value("${sixpay.security.m2m.audience:${SIXPAY_M2M_AUDIENCE:sixpay-api}}") String securityAudience) {
        if (administrationAudience.isBlank() || !administrationAudience.equals(securityAudience))
            throw new IllegalStateException("M2M audience configuration mismatch");
        PartnerProvisioningEligibilityPort preflight = eligibility::isActivePartner;
        return new PartnerM2mProvisioningService(keycloak, identities, preflight, users, coordination, entitlements);
    }
}
