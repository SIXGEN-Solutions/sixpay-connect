package com.sixpay.payment.configuration;

import com.sixpay.common.identifier.IdentifierGenerator;
import com.sixpay.common.identifier.UuidIdentifierGenerator;
import com.sixpay.common.time.SystemTimeProvider;
import com.sixpay.common.time.TimeProvider;
import com.sixpay.payment.PaymentModule;
import com.sixpay.payment.application.service.PaymentInitiationDeadline;
import com.sixpay.payment.application.port.output.partner.AuthenticatedPartnerCallerPort;
import com.sixpay.payment.application.port.output.partner.PartnerIdentityResolutionPort;
import com.sixpay.payment.application.port.output.partner.ResolvedPartnerIdentity;
import com.sixpay.payment.application.service.PartnerIdentityAlignmentService;
import com.sixpay.payment.infrastructure.audit.PaymentAuditEntity;
import com.sixpay.payment.infrastructure.audit.PaymentAuditRepository;
import com.sixpay.payment.infrastructure.idempotency.PaymentIdempotencyEntity;
import com.sixpay.payment.infrastructure.idempotency.PaymentIdempotencyRepository;
import com.sixpay.payment.infrastructure.outbox.PaymentOutboxEntity;
import com.sixpay.payment.infrastructure.outbox.PaymentOutboxRepository;
import com.sixpay.payment.infrastructure.persistence.PaymentJpaEntity;
import com.sixpay.payment.infrastructure.persistence.PaymentSpringDataRepository;
import jakarta.persistence.EntityManager;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import java.util.Optional;
import java.util.UUID;

@AutoConfiguration
@EnableConfigurationProperties({PaymentInitiationProperties.class, PaymentFinancialProperties.class})
@ConditionalOnClass({
        EntityManager.class,
        JpaRepository.class
})
@ComponentScan(
        basePackageClasses = PaymentModule.class,
        excludeFilters = {
                @ComponentScan.Filter(
                        type = FilterType.CUSTOM,
                        classes = TypeExcludeFilter.class
                ),
                @ComponentScan.Filter(
                        type = FilterType.CUSTOM,
                        classes =
                                AutoConfigurationExcludeFilter.class
                )
        }
)
@EntityScan(
        basePackageClasses = {
                PaymentJpaEntity.class,
                PaymentAuditEntity.class,
                PaymentOutboxEntity.class,
                PaymentIdempotencyEntity.class
        }
)
@EnableJpaRepositories(
        basePackageClasses = {
                PaymentSpringDataRepository.class,
                PaymentAuditRepository.class,
                PaymentOutboxRepository.class,
                PaymentIdempotencyRepository.class
        }
)
public class PaymentModuleConfiguration {


    @Bean
    @ConditionalOnMissingBean
    AuthenticatedPartnerCallerPort authenticatedPartnerCallerPort() {
        return Optional::<String>empty;
    }

    @Bean
    @ConditionalOnMissingBean
    PartnerIdentityResolutionPort partnerIdentityResolutionPort() {
        return new PartnerIdentityResolutionPort() {
            @Override
            public Optional<ResolvedPartnerIdentity> resolveAuthenticatedPartner(
                    String authenticatedSubject
            ) {
                return Optional.empty();
            }

            @Override
            public Optional<ResolvedPartnerIdentity> findByPartnerIdentifier(
                    String partnerIdentifier
            ) {
                return Optional.empty();
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean
    PartnerIdentityAlignmentService partnerIdentityAlignmentService(
            PartnerIdentityResolutionPort resolutionPort
    ) {
        return new PartnerIdentityAlignmentService(resolutionPort);
    }

    @Bean
    @ConditionalOnMissingBean
    TimeProvider paymentTimeProvider() {
        return new SystemTimeProvider();
    }

    @Bean
    @ConditionalOnMissingBean
    PaymentInitiationDeadline paymentInitiationDeadline(
            PaymentInitiationProperties properties
    ) {
        return new PaymentInitiationDeadline(properties.deadline());
    }

    @Bean
    @ConditionalOnMissingBean
    IdentifierGenerator<UUID> paymentIdentifierGenerator() {
        return new UuidIdentifierGenerator();
    }
}
