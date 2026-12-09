package com.sixpay.administration.api;

import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase;
import com.sixpay.security.application.port.input.RevocationReconciliationHttpBoundary;
import com.sixpay.security.authentication.AuthenticatedUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class PartnerM2mRevocationReconciliationControllerTest {
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    @Test void evenPersistedAdminCannotBypassApprovedChain() {
        var useCase = mock(PartnerM2mRevocationReconciliationUseCase.class);
        var controller = new PartnerM2mRevocationReconciliationController(useCase, request -> false);
        var request = new MockHttpServletRequest("POST", RevocationReconciliationHttpBoundary.PATH);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedUser("admin", "admin", Set.of("ROLE_ADMIN")), null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        SecurityContextHolder.setContext(context);
        request.getSession().setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        request.getSession().setAttribute("com.sixpay.security.authentication.method", "LOCAL");
        request.addHeader("X-XSRF-TOKEN", "synthetic");
        assertThrows(AccessDeniedException.class, () -> controller.reconcile("{}", request));
        verifyNoInteractions(useCase);
    }
}
