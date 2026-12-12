package com.sixpay.bootstrap.configuration;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Contact;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@OpenAPIDefinition(
        info = @Info(
                title = "SIXPAY CONNECT API",
                version = "v1",
                description = "Official REST API of SIXPAY CONNECT",
                contact = @Contact(
                        name = "SIXGEN Solutions",
                        url = "https://github.com/SIXGEN-Solutions"
                )
        )
)
@SecurityScheme(
        name = "bearerAuth",
        type = SecuritySchemeType.HTTP,
        scheme = "bearer",
        bearerFormat = "JWT",
        description =
                "OAuth2 access token issued for SIXPAY CONNECT"
)
@SecurityScheme(
        name = "subscriptionKey",
        type = SecuritySchemeType.APIKEY,
        in = io.swagger.v3.oas.annotations.enums.SecuritySchemeIn.HEADER,
        paramName = "X-Subscription-Key",
        description = "TRESOR PAY MVP subscription key"
)
public class OpenApiConfiguration {

    @Bean
    GroupedOpenApi securityOpenApi() {
        return GroupedOpenApi.builder()
                .group("security")
                .displayName("Security API")
                .pathsToMatch(
                        "/api/v1/auth",
                        "/api/v1/auth/**"
                )
                .build();
    }

    @Bean
    GroupedOpenApi partnerOpenApi() {
        return GroupedOpenApi.builder()
                .group("partner")
                .displayName("Partner API")
                .pathsToMatch(
                        "/api/v1/partners/**"
                )
                .build();
    }

    @Bean
    GroupedOpenApi customerOpenApi() {
        return GroupedOpenApi.builder()
                .group("customer")
                .displayName("Customer API")
                .pathsToMatch(
                        "/internal/api/v1/customers",
                        "/internal/api/v1/customers/**",
                        "/internal/api/v1/subscriptions",
                        "/internal/api/v1/subscriptions/**",
                        "/internal/api/v1/observed-customers",
                        "/internal/api/v1/observed-customers/**",
                        "/internal/api/v1/customer-audit-records",
                        "/internal/api/v1/customer-audit-records/**"
                )
                .build();
    }

    @Bean
    GroupedOpenApi paymentOpenApi() {
        return GroupedOpenApi.builder()
                .group("payment")
                .displayName("Payment API")
                .pathsToMatch(
                        "/api/v1/payments/**",
                        "/internal/api/v1/payments/**"
                )
                .pathsToExclude(
                        "/internal/api/v1/payments/*/timeline"
                )
                .build();
    }

    @Bean
    GroupedOpenApi administrationOpenApi() {
        return GroupedOpenApi.builder()
                .group("administration")
                .displayName("Administration API")
                .pathsToMatch(
                        "/internal/api/v1/administration/users",
                        "/internal/api/v1/administration/users/**",
                        "/internal/api/v1/administration/overview",
                        "/internal/api/v1/administration/settings",
                        "/internal/api/v1/administration/integrations",
                        "/internal/api/v1/administration/dynamic-settings",
                        "/internal/api/v1/administration/dynamic-settings/**",
                        "/internal/api/v1/administration/directory-users",
                        "/internal/api/v1/administration/directory-users/**",
                        "/internal/api/v1/administration/m2m-provisioning",
                        "/internal/api/v1/administration/m2m-lifecycle/**",
                        "/internal/api/v1/administration/m2m-entitlements/**",
                        "/internal/api/v1/incidents",
                        "/internal/api/v1/incidents/**"
                )
                .build();
    }

    @Bean
    GroupedOpenApi reportingOpenApi() {
        return GroupedOpenApi.builder()
                .group("reporting")
                .displayName("Payment Audit API")
                .pathsToMatch(
                        "/internal/api/v1/payments/*/timeline",
                        "/internal/api/v1/payment-audit-records",
                        "/internal/api/v1/payment-audit-records/**",
                        "/internal/api/v1/payment-audit-exports",
                        "/internal/api/v1/payment-audit-exports/**"
                )
                .build();
    }

    @Bean
    GroupedOpenApi accountingOpenApi() {
        return GroupedOpenApi.builder()
                .group("accounting")
                .displayName("Accounting API")
                .pathsToMatch(
                        "/internal/api/v1/accounting-batches",
                        "/internal/api/v1/accounting-batches/**",
                        "/internal/api/v1/accounting-t1-executions",
                        "/internal/api/v1/accounting-t1-executions/**",
                        "/internal/api/v1/accounting-t1-operations",
                        "/internal/api/v1/accounting-t1-operations/**",
                        "/internal/api/v1/accounting-tfj-operations",
                        "/internal/api/v1/accounting-tfj-operations/**"
                )
                .build();
    }
}
