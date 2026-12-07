package com.sixpay.bootstrap.integration.partner;

import com.sixpay.administration.application.port.input.PartnerM2mActivationUseCase;
import com.sixpay.administration.application.port.input.PartnerM2mEmergencyRevocationUseCase;
import com.sixpay.administration.application.service.PartnerM2mEmergencyRevocationService;
import com.sixpay.administration.application.port.output.M2mEmergencyRevocationOperationPort;
import com.sixpay.administration.infrastructure.persistence.JdbcM2mEmergencyRevocationOperationAdapter;
import com.sixpay.administration.application.port.input.PartnerM2mRecoveryAssessmentUseCase;
import com.sixpay.administration.application.port.input.PartnerM2mRecoveryCompletionUseCase;
import com.sixpay.administration.application.service.PartnerM2mRecoveryCompletionService;
import com.sixpay.security.application.port.input.PartnerM2mActivationAuditEvidenceQuery;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.administration.application.port.output.M2mActivationOperationPort;
import com.sixpay.administration.application.port.output.PartnerProvisioningEligibilityPort;
import com.sixpay.administration.application.service.PartnerM2mActivationService;
import com.sixpay.administration.application.service.M2mLifecycleCoordinationService;
import com.sixpay.administration.infrastructure.persistence.JdbcM2mLifecycleCoordinationAdapter;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;
import com.sixpay.administration.application.service.PartnerM2mRecoveryAssessmentService;
import com.sixpay.administration.infrastructure.persistence.JdbcM2mActivationOperationAdapter;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.application.port.output.PartnerEligibilityPort;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Composition only. Business workflow belongs to Administration. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "sixpay.administration.keycloak", name = "enabled", havingValue = "true")
public class PartnerM2mActivationWiringConfiguration {
    @Bean
    @ConditionalOnProperty(prefix = "sixpay.administration.m2m-entitlements", name = "enabled", havingValue = "true")
    @org.springframework.context.annotation.Profile("m2m-local & !production & !preproduction & !dev & !standalone")
    @ConditionalOnProperty(prefix = "sixpay.security.m2m", name = {"enabled", "strict-entitlements-enabled"}, havingValue = "true")
    @ConditionalOnProperty(prefix = "sixpay.administration.m2m-recovery", name = "maintenance-enabled", havingValue = "false", matchIfMissing = true)
    com.sixpay.administration.application.service.PartnerM2mEntitlementProjectionService partnerM2mEntitlementProjectionService(
            M2mEntitlementManagementUseCase entitlements,
            com.sixpay.administration.application.port.output.KeycloakM2mEntitlementProjectionPort projection,
            M2mLifecycleCoordinationService coordination, CurrentUserProvider users) {
        return new com.sixpay.administration.application.service.PartnerM2mEntitlementProjectionService(
                entitlements, projection, coordination, users);
    }

    @Bean
    M2mLifecycleCoordinationService m2mLifecycleCoordinationService(JdbcTemplate jdbc) {
        return new M2mLifecycleCoordinationService(new JdbcM2mLifecycleCoordinationAdapter(jdbc));
    }

    @Bean
    M2mEmergencyRevocationOperationPort m2mEmergencyRevocationOperationPort(JdbcTemplate jdbc) {
        return new JdbcM2mEmergencyRevocationOperationAdapter(jdbc);
    }

    @Bean
    PartnerM2mEmergencyRevocationUseCase partnerM2mEmergencyRevocationUseCase(
            KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase identities, CurrentUserProvider users,
            M2mEmergencyRevocationOperationPort operations, M2mLifecycleCoordinationService coordination) {
        return new PartnerM2mEmergencyRevocationService(keycloak, identities, users, operations, coordination);
    }

    @Bean
    M2mActivationOperationPort m2mActivationOperationPort(JdbcTemplate jdbc) {
        return new JdbcM2mActivationOperationAdapter(jdbc);
    }
    @Bean
    PartnerM2mRecoveryAssessmentUseCase partnerM2mRecoveryAssessmentUseCase(
            KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase identities, PartnerEligibilityPort eligibility,
            CurrentUserProvider users, M2mActivationOperationPort operations, M2mEntitlementManagementUseCase entitlements) {
        PartnerProvisioningEligibilityPort partner = eligibility::isActivePartner;
        return new PartnerM2mRecoveryAssessmentService(keycloak, identities, partner, users, operations, entitlements);
    }

    @Bean
    @ConditionalOnProperty(prefix = "sixpay.administration.m2m-recovery", name = "maintenance-enabled", havingValue = "true")
    PartnerM2mRecoveryCompletionUseCase partnerM2mRecoveryCompletionUseCase(
            KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase identities, PartnerEligibilityPort eligibility,
            CurrentUserProvider users, M2mActivationOperationPort operations,
            PartnerM2mActivationAuditEvidenceQuery audits, M2mLifecycleCoordinationService coordination,
            M2mEntitlementManagementUseCase entitlements) {
        return new PartnerM2mRecoveryCompletionService(keycloak, identities,
                eligibility::isActivePartner, users, operations, audits, coordination, entitlements);
    }

    @Bean
    PartnerM2mActivationUseCase partnerM2mActivationUseCase(KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase identities, PartnerEligibilityPort eligibility,
            CurrentUserProvider users, M2mActivationOperationPort operations,
            M2mLifecycleCoordinationService coordination, M2mEntitlementManagementUseCase entitlements) {
        PartnerProvisioningEligibilityPort partner = eligibility::isActivePartner;
        return new PartnerM2mActivationService(keycloak, identities, partner, users, operations, coordination, entitlements);
    }
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "sixpay.administration.m2m-rotation", name = "enabled", havingValue = "true")
    com.sixpay.administration.application.port.output.M2mSecretRotationOperationPort
            m2mSecretRotationOperationPort(JdbcTemplate jdbc) {
        return new com.sixpay.administration.infrastructure.persistence.JdbcM2mSecretRotationOperationAdapter(jdbc);
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "sixpay.administration.m2m-rotation", name = "enabled", havingValue = "true")
    com.sixpay.administration.application.port.input.PartnerM2mSecretRotationUseCase
            partnerM2mSecretRotationUseCase(
                    KeycloakM2mClientAdministrationPort clients,
                    com.sixpay.administration.application.port.output.KeycloakM2mSecretRotationPort rotation,
                    com.sixpay.administration.application.port.output.M2mRotationVaultPort vault,
                    com.sixpay.administration.application.port.output.M2mSecretRotationOperationPort operations,
                    M2mEmergencyRevocationOperationPort revocations,
                    PartnerMachineIdentityManagementUseCase identities,
                    PartnerEligibilityPort eligibility, CurrentUserProvider users,
                    M2mLifecycleCoordinationService coordination, M2mEntitlementManagementUseCase entitlements) {
        return new com.sixpay.administration.application.service.PartnerM2mSecretRotationService(
                clients, rotation, vault, operations, revocations, identities,
                eligibility::isActivePartner, users, coordination, entitlements);
    }

}
