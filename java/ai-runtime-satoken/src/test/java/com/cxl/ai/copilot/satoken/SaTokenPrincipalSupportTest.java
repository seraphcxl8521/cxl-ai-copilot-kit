package com.cxl.ai.copilot.satoken;

import com.cxl.ai.copilot.core.principal.PrincipalContext;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SaTokenPrincipalSupportTest {

    @Test
    void mapsLoginIdAttributesIntoPrincipalContext() {
        SaTokenPrincipalSupport support = new SaTokenPrincipalSupport(loginId -> {
            if (!"42".equals(loginId)) {
                return null;
            }
            return new SaTokenPrincipalSupport.PrincipalAttributes(
                    "tenant-a", "42", "TENANT", Set.of("ORDER_VIEW"),
                    Map.of("region", Set.of("r1")), false, PrincipalContext.ActorType.HUMAN);
        });

        Optional<PrincipalContext> principal = support.toPrincipal("42");
        assertTrue(principal.isPresent());
        assertEquals("tenant-a", principal.get().tenantId());
        assertEquals("42", principal.get().userId());
        assertEquals("TENANT", principal.get().audience());
        assertTrue(principal.get().hasAuthority("ORDER_VIEW"));
        assertEquals(Set.of("r1"), principal.get().scopeValues("region"));
        assertEquals(PrincipalContext.ActorType.HUMAN, principal.get().actorType());
    }

    @Test
    void fallsBackToDefaultPrincipalForUnknownLoginId() {
        SaTokenPrincipalSupport support = new SaTokenPrincipalSupport(loginId -> null, "default-tenant");
        PrincipalContext principal = support.toPrincipal("99").orElseThrow();
        assertEquals("default-tenant", principal.tenantId());
        assertEquals("99", principal.userId());
        assertEquals(PrincipalContext.DEFAULT_AUDIENCE, principal.audience());
        assertTrue(support.toPrincipal("  ").isEmpty());
    }
}
