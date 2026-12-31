package com.sixpay.security.configuration;

import com.sixpay.security.application.port.output.FindLinkedIdentityPort;
import com.sixpay.security.application.port.input.BootstrapLdapAdministratorUseCase;
import com.sixpay.security.application.port.input.DirectoryUserLookupUseCase;
import com.sixpay.security.application.port.input.ProvisionLdapSecurityUserUseCase;
import com.sixpay.security.application.port.input.SecurityUserAdministrationUseCase;
import com.sixpay.security.application.port.output.LdapSecurityUserProvisioningPort;
import com.sixpay.security.application.port.output.PasswordHistoryPort;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.application.port.output.M2mEntitlementStore;
import com.sixpay.security.infrastructure.authentication.machine.JpaM2mEntitlementStoreAdapter;
import com.sixpay.security.infrastructure.authentication.machine.M2mEntitlementPolicySpringDataRepository;
import com.sixpay.security.infrastructure.authentication.machine.M2mEntitlementScopeSpringDataRepository;
import com.sixpay.security.infrastructure.authentication.machine.M2mEntitlementOperationSpringDataRepository;
import com.sixpay.security.application.port.input.PartnerM2mActivationAuditEvidenceQuery;
import com.sixpay.security.infrastructure.administration.JdbcPartnerM2mActivationAuditEvidenceAdapter;
import org.springframework.jdbc.core.JdbcTemplate;
import com.sixpay.security.application.port.output.SecurityUserAdministrationPort;
import com.sixpay.security.application.service.LdapAdministratorBootstrapService;
import com.sixpay.security.application.service.ProvisionLdapSecurityUserService;
import com.sixpay.security.application.service.DisabledLdapSecurityUserProvisioningService;
import com.sixpay.security.application.service.SecurityUserAdministrationService;
import com.sixpay.security.domain.authentication.PasswordPolicy;
import com.sixpay.security.infrastructure.administration.JpaLdapSecurityUserProvisioningAdapter;
import com.sixpay.security.infrastructure.administration.JpaSecurityAuditAdapter;
import com.sixpay.security.infrastructure.administration.JpaSecurityUserAdministrationAdapter;
import com.sixpay.security.infrastructure.administration.SecurityAuditJpaEntity;
import com.sixpay.security.infrastructure.administration.SecurityAuditSpringDataRepository;
import com.sixpay.security.infrastructure.authentication.audit.AuthenticationAuditJpaEntity;
import com.sixpay.security.infrastructure.authentication.audit.AuthenticationAuditSpringDataRepository;
import com.sixpay.security.infrastructure.authentication.identity.SecurityUserAccountJpaEntity;
import com.sixpay.security.infrastructure.authentication.identity.SecurityUserAccountSpringDataRepository;
import com.sixpay.security.infrastructure.authentication.identity.SecurityUserIdentityJpaEntity;
import com.sixpay.security.infrastructure.authentication.identity.JpaLinkedIdentityAdapter;
import com.sixpay.security.infrastructure.authentication.identity.SecurityUserIdentitySpringDataRepository;
import com.sixpay.security.infrastructure.authentication.persistence.JpaPasswordHistoryAdapter;
import com.sixpay.security.infrastructure.authentication.persistence.LocalAuthenticationUserJpaEntity;
import com.sixpay.security.infrastructure.authentication.persistence.LocalAuthenticationUserSpringDataRepository;
import com.sixpay.security.infrastructure.authentication.persistence.PasswordHistoryJpaEntity;
import com.sixpay.security.infrastructure.authentication.persistence.PasswordHistorySpringDataRepository;
import org.springframework.beans.factory.ObjectProvider;
import com.sixpay.security.infrastructure.authentication.machine.PartnerMachineIdentityJpaEntity;
import com.sixpay.security.infrastructure.authentication.machine.PartnerMachineIdentitySpringDataRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PasswordPolicyProperties.class)
@EntityScan(basePackageClasses = {
        SecurityUserAccountJpaEntity.class, SecurityUserIdentityJpaEntity.class,
        LocalAuthenticationUserJpaEntity.class, PasswordHistoryJpaEntity.class,
        AuthenticationAuditJpaEntity.class, SecurityAuditJpaEntity.class,
        PartnerMachineIdentityJpaEntity.class
})
@EnableJpaRepositories(basePackageClasses = {
        SecurityUserAccountSpringDataRepository.class, SecurityUserIdentitySpringDataRepository.class,
        LocalAuthenticationUserSpringDataRepository.class, PasswordHistorySpringDataRepository.class,
        AuthenticationAuditSpringDataRepository.class, SecurityAuditSpringDataRepository.class,
        PartnerMachineIdentitySpringDataRepository.class
})
public class SecurityAdministrationConfiguration {
    @Bean @ConditionalOnMissingBean(M2mEntitlementStore.class)
    @org.springframework.context.annotation.Lazy
    M2mEntitlementStore m2mEntitlementStore(M2mEntitlementPolicySpringDataRepository policies,
            M2mEntitlementScopeSpringDataRepository scopes, M2mEntitlementOperationSpringDataRepository operations,
            JdbcTemplate jdbc) {
        return new JpaM2mEntitlementStoreAdapter(policies, scopes, operations, jdbc);
    }
    @Bean @ConditionalOnMissingBean(SecurityAuditPort.class)
    SecurityAuditPort securityAuditPort(SecurityAuditSpringDataRepository repository) {
        return new JpaSecurityAuditAdapter(repository);
    }

    @Bean @ConditionalOnMissingBean(PartnerM2mActivationAuditEvidenceQuery.class)
    PartnerM2mActivationAuditEvidenceQuery partnerM2mActivationAuditEvidenceQuery(JdbcTemplate jdbc) {
        return new JdbcPartnerM2mActivationAuditEvidenceAdapter(jdbc);
    }

    @Bean
    @ConditionalOnMissingBean(com.sixpay.security.application.service.PartnerM2mRevocationEvidenceService.class)
    com.sixpay.security.application.service.PartnerM2mRevocationEvidenceService partnerM2mRevocationEvidenceService(
            JdbcTemplate jdbc, SecurityAuditPort audit,
            com.sixpay.security.authentication.CurrentUserProvider users) {
        return new com.sixpay.security.application.service.PartnerM2mRevocationEvidenceService(
                new com.sixpay.security.infrastructure.administration.JdbcPartnerM2mRevocationEvidenceAdapter(jdbc), audit, users);
    }

    @Bean @ConditionalOnMissingBean(PasswordPolicy.class)
    PasswordPolicy passwordPolicy(PasswordPolicyProperties properties) { return properties.toDomain(); }

    @Bean @ConditionalOnMissingBean(JpaPasswordHistoryAdapter.class)
    JpaPasswordHistoryAdapter passwordHistoryAdapter(
            LocalAuthenticationUserSpringDataRepository localRepository,
            PasswordHistorySpringDataRepository historyRepository
    ) { return new JpaPasswordHistoryAdapter(localRepository, historyRepository); }

    @Bean @ConditionalOnMissingBean(PasswordHistoryPort.class)
    PasswordHistoryPort passwordHistoryPort(JpaPasswordHistoryAdapter adapter) { return adapter; }

    @Bean @ConditionalOnMissingBean(JpaSecurityUserAdministrationAdapter.class)
    JpaSecurityUserAdministrationAdapter securityUserAdministrationAdapter(
            SecurityUserAccountSpringDataRepository userRepository,
            SecurityUserIdentitySpringDataRepository identityRepository,
            LocalAuthenticationUserSpringDataRepository localRepository,
            SecurityAuditSpringDataRepository auditRepository
    ) { return new JpaSecurityUserAdministrationAdapter(userRepository, identityRepository, localRepository, auditRepository); }

    @Bean @ConditionalOnMissingBean(SecurityUserAdministrationPort.class)
    SecurityUserAdministrationPort securityUserAdministrationPort(JpaSecurityUserAdministrationAdapter adapter) { return adapter; }

    @Bean @ConditionalOnMissingBean(SecurityUserAdministrationUseCase.class)
    SecurityUserAdministrationUseCase securityUserAdministrationUseCase(
            SecurityUserAdministrationPort administrationPort,
            SecurityAuditPort auditPort,
            ObjectProvider<PasswordEncoder> encoderProvider,
            PasswordPolicy passwordPolicy,
            PasswordHistoryPort passwordHistoryPort
    ) {
        PasswordEncoder encoder = encoderProvider.getIfAvailable(() -> new BCryptPasswordEncoder(12));
        return new SecurityUserAdministrationService(
                administrationPort, auditPort, encoder, passwordPolicy, passwordHistoryPort
        );
    }

    @Bean
    @ConditionalOnMissingBean(LdapSecurityUserProvisioningPort.class)
    LdapSecurityUserProvisioningPort ldapSecurityUserProvisioningPort(
            SecurityUserAccountSpringDataRepository userRepository,
            SecurityUserIdentitySpringDataRepository identityRepository,
            SecurityUserAdministrationUseCase administrationUseCase
    ) {
        return new JpaLdapSecurityUserProvisioningAdapter(
                userRepository,
                identityRepository,
                administrationUseCase
        );
    }

    @Bean
    @ConditionalOnMissingBean(ProvisionLdapSecurityUserUseCase.class)
    @ConditionalOnProperty(
            prefix = "sixpay.security.authentication.ldap",
            name = "enabled",
            havingValue = "true"
    )
    ProvisionLdapSecurityUserUseCase provisionLdapSecurityUserUseCase(
            DirectoryUserLookupUseCase directoryLookup,
            LdapSecurityUserProvisioningPort provisioningPort
    ) {
        return new ProvisionLdapSecurityUserService(
                directoryLookup,
                provisioningPort
        );
    }

    @Bean
    @ConditionalOnMissingBean(ProvisionLdapSecurityUserUseCase.class)
    @ConditionalOnProperty(
            prefix = "sixpay.security.authentication.ldap",
            name = "enabled",
            havingValue = "false",
            matchIfMissing = true
    )
    ProvisionLdapSecurityUserUseCase disabledProvisionLdapSecurityUserUseCase() {
        return new DisabledLdapSecurityUserProvisioningService();
    }

    @Bean
    @ConditionalOnMissingBean(FindLinkedIdentityPort.class)
    FindLinkedIdentityPort findLinkedIdentityPort(
            SecurityUserIdentitySpringDataRepository identityRepository
    ) {
        return new JpaLinkedIdentityAdapter(identityRepository);
    }

    @Bean
    @ConditionalOnMissingBean(BootstrapLdapAdministratorUseCase.class)
    BootstrapLdapAdministratorUseCase bootstrapLdapAdministratorUseCase(
            SecurityUserAdministrationPort administrationPort,
            SecurityUserAdministrationUseCase administrationUseCase
    ) {
        return new LdapAdministratorBootstrapService(
                administrationPort,
                administrationUseCase
        );
    }
}
