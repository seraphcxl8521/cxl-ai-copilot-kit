package com.cxl.ai.copilot.oauth;

import com.cxl.ai.copilot.core.error.AiException;
import com.cxl.ai.copilot.core.principal.PrincipalContext;
import com.cxl.ai.copilot.mcp.security.AgentTokenAuthenticator;
import com.cxl.ai.copilot.oauth.autoconfigure.AgentOAuthProperties;
import com.cxl.ai.copilot.oauth.model.OAuthGrant;
import com.cxl.ai.copilot.oauth.security.AgentJwtTokenCodec;
import com.cxl.ai.copilot.oauth.security.DefaultAgentTokenAuthenticator;
import com.cxl.ai.copilot.oauth.store.InMemoryOAuthGrantStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultAgentTokenAuthenticatorTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef-test-secret";
    private static final long GRANT_ID = 77L;

    private InMemoryOAuthGrantStore grantStore;
    private AgentJwtTokenCodec codec;
    private DefaultAgentTokenAuthenticator authenticator;

    @BeforeEach
    void setUp() {
        grantStore = new InMemoryOAuthGrantStore();
        codec = new AgentJwtTokenCodec(SECRET);
        AgentOAuthProperties properties = new AgentOAuthProperties();
        properties.setAllowedScopes(List.of("agent:read"));
        properties.setRequiredScope("agent:read");
        authenticator = new DefaultAgentTokenAuthenticator(properties, codec, grantStore);
        LocalDateTime now = LocalDateTime.now();
        grantStore.save(new OAuthGrant(
                GRANT_ID, "t1", "u1", "client-a",
                List.of("agent:read"), Map.of("region", List.of("r1")),
                "hash", "ACTIVE", now.plusDays(1), now, null, null, now, now));
    }

    private String token(List<String> scopes, long grantId, long ttl) {
        return codec.issueAccessToken("t1", "u1", "TENANT", "client-a", grantId,
                scopes, Map.of("region", List.of("r1")), ttl);
    }

    @Test
    void authenticatesValidTokenIntoAgentPrincipal() {
        Optional<AgentTokenAuthenticator.AuthenticatedAgent> result = authenticator.authenticate(
                token(List.of("agent:read"), GRANT_ID, 3600));
        assertTrue(result.isPresent());
        AgentTokenAuthenticator.AuthenticatedAgent agent = result.get();
        assertEquals("client-a", agent.clientId());
        assertEquals(String.valueOf(GRANT_ID), agent.grantId());
        assertEquals("t1", agent.principal().tenantId());
        assertEquals("u1", agent.principal().userId());
        assertEquals("TENANT", agent.principal().audience());
        assertEquals(PrincipalContext.ActorType.AGENT, agent.principal().actorType());
        assertTrue(agent.principal().hasAuthority("agent:read"));
        assertEquals(java.util.Set.of("r1"), agent.principal().scopeValues("region"));
    }

    @Test
    void validatesIssuerClockSkewAndExpectedAudience() {
        AgentJwtTokenCodec issuerCodec = new AgentJwtTokenCodec(SECRET, "https://issuer.example", 30);
        String token = issuerCodec.issueAccessToken("t1", "u1", "TENANT", "client-a", GRANT_ID,
                List.of("agent:read"), Map.of(), 3600);
        assertEquals("https://issuer.example", issuerCodec.parseAndVerify(token).issuer());
        AgentJwtTokenCodec otherIssuer = new AgentJwtTokenCodec(SECRET, "https://other.example", 30);
        assertThrows(AiException.class, () -> otherIssuer.parseAndVerify(token));

        AgentOAuthProperties properties = new AgentOAuthProperties();
        properties.setAllowedScopes(List.of("agent:read"));
        properties.setRequiredScope("agent:read");
        properties.setJwtExpectedAudience("OTHER");
        DefaultAgentTokenAuthenticator strict = new DefaultAgentTokenAuthenticator(
                properties, issuerCodec, grantStore);
        assertFalse(strict.authenticate(token).isPresent());

        properties.setJwtExpectedAudience("TENANT");
        assertTrue(strict.authenticate(token).isPresent());
    }

    @Test
    void rejectsMissingScopeTamperedExpiredOrRevokedTokens() {
        assertFalse(authenticator.authenticate(token(List.of("other:scope"), GRANT_ID, 3600)).isPresent());
        assertFalse(authenticator.authenticate("not-a-jwt").isPresent());
        String valid = token(List.of("agent:read"), GRANT_ID, 3600);
        assertFalse(authenticator.authenticate(valid + "x").isPresent());
        grantStore.markRevoked("t1", GRANT_ID, LocalDateTime.now());
        assertFalse(authenticator.authenticate(valid).isPresent());

        LocalDateTime now = LocalDateTime.now();
        grantStore.save(new OAuthGrant(
                GRANT_ID, "t1", "u1", "client-a", List.of("agent:read"), Map.of(),
                "hash2", "ACTIVE", now.minusMinutes(1), now, null, null, now, now));
        assertFalse(authenticator.authenticate(valid).isPresent());
    }
}
