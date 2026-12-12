package com.sixpay.security.infrastructure.authentication.machine;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import static org.assertj.core.api.Assertions.assertThat;

class M2mJwtPolicyTest {
    private static final String ISSUER = "https://example.invalid/realms/m2m";
    private Jwt jwt(String issuer, long expiryOffset, long notBeforeOffset) {
        Instant now = Instant.now();
        return Jwt.withTokenValue("test").header("alg", "RS256").header("typ", "JWT")
                .issuer(issuer).subject("machine").issuedAt(now.minusSeconds(120))
                .expiresAt(now.plusSeconds(expiryOffset)).notBefore(now.plusSeconds(notBeforeOffset)).build();
    }
    private boolean accepted(Jwt jwt) {
        return !M2mJwtAuthenticationFilter.policyValidator(ISSUER,
                value -> OAuth2TokenValidatorResult.success()).validate(jwt).hasErrors();
    }
    @Test void acceptsWithinTolerance() { assertThat(accepted(jwt(ISSUER, -10, -120))).isTrue(); }
    @Test void rejectsBeyondTolerance() { assertThat(accepted(jwt(ISSUER, -45, -120))).isFalse(); }
    @Test void rejectsPrematureToken() { assertThat(accepted(jwt(ISSUER, 120, 45))).isFalse(); }
    @Test void rejectsWrongIssuer() { assertThat(accepted(jwt("https://wrong.invalid", 120, -120))).isFalse(); }
}
