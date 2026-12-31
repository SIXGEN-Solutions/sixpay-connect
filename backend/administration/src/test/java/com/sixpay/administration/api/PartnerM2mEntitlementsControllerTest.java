package com.sixpay.administration.api;

import com.sixpay.administration.application.service.PartnerM2mEntitlementProjectionService;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase.PolicyView;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase.ReplaceCommand;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.access.AccessDeniedException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PartnerM2mEntitlementsControllerTest {
    private final PartnerM2mEntitlementProjectionService service = mock(PartnerM2mEntitlementProjectionService.class);
    private final PartnerM2mEntitlementsController controller = new PartnerM2mEntitlementsController(service);
    private final Map<String,Object> body = Map.of("partnerIdentifier", "partner", "scopes", List.of(),
            "expectedVersion", 0, "correlationId", "corr", "reason", "withdraw");
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    private MockHttpServletRequest session() {
        var request = new MockHttpServletRequest();
        var principal = new AuthenticatedUser("admin", "admin", Set.of("ROLE_ADMIN"));
        var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
        request.getSession().setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        return request;
    }
    @Test void acceptsEmptyReplacementForHumanSession() {
        var result = new PolicyView("client", "partner", Set.of(), Set.of(), 1, "CONFIRMED");
        when(service.replace("client", new ReplaceCommand("partner", List.of(), 0, "corr", "withdraw"))).thenReturn(result);
        assertEquals(result, controller.replace("client", body, session()));
    }
    @Test void rejectsBearerEvenWithSession() {
        var request = session();
        request.addHeader("Authorization", "Bearer example");
        assertThrows(AccessDeniedException.class, () -> controller.replace("client", body, request));
        verifyNoInteractions(service);
    }
    @Test void rejectsPrincipalWithoutSession() {
        session();
        assertThrows(AccessDeniedException.class, () -> controller.get("client", new MockHttpServletRequest()));
        verifyNoInteractions(service);
    }
    @Test void rejectsUnknownFieldAndFractionalVersion() {
        var invalid = new java.util.HashMap<>(body);
        invalid.put("extra", true);
        assertThrows(IllegalArgumentException.class, () -> controller.replace("client", invalid, session()));
        invalid.remove("extra");
        invalid.put("expectedVersion", 0.5);
        assertThrows(IllegalArgumentException.class, () -> controller.replace("client", invalid, session()));
        verifyNoInteractions(service);
    }
    @Test void publicSecurityFailuresMapToContractStatuses() {
        var advice = new PartnerM2mEntitlementsApiExceptionHandler();
        assertEquals(404, advice.missing(new com.sixpay.security.application.port.input.M2mEntitlementIdentityNotFoundException()).getStatus());
        assertEquals(409, advice.conflict(new com.sixpay.security.application.port.input.M2mEntitlementPartnerNotActiveException()).getStatus());
    }
}
