package com.cxl.ai.copilot.oauth.security;

import com.cxl.ai.copilot.core.principal.PrincipalContext;
import com.cxl.ai.copilot.mcp.security.AgentTokenAuthenticator;
import com.cxl.ai.copilot.oauth.autoconfigure.AgentOAuthProperties;
import com.cxl.ai.copilot.oauth.model.OAuthGrant;
import com.cxl.ai.copilot.oauth.store.OAuthGrantStore;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public class DefaultAgentTokenAuthenticator implements AgentTokenAuthenticator {

    private final AgentOAuthProperties properties;
    private final AgentJwtTokenCodec tokenCodec;
    private final OAuthGrantStore grantStore;

    public DefaultAgentTokenAuthenticator(AgentOAuthProperties properties,
                                          AgentJwtTokenCodec tokenCodec,
                                          OAuthGrantStore grantStore) {
        this.properties = properties;
        this.tokenCodec = tokenCodec;
        this.grantStore = grantStore;
    }

    @Override
    public Optional<AuthenticatedAgent> authenticate(String bearerToken) {
        if (bearerToken == null || bearerToken.isBlank()) {
            return Optional.empty();
        }
        try {
            AgentJwtTokenCodec.AgentTokenClaims claims = tokenCodec.parseAndVerify(bearerToken.trim());
            if (!AgentJwtTokenCodec.ACTOR_AGENT.equals(claims.act())) {
                return Optional.empty();
            }
            String expectedAudience = properties.getJwtExpectedAudience();
            if (expectedAudience != null && !expectedAudience.isBlank()
                    && !expectedAudience.equals(claims.audience())) {
                return Optional.empty();
            }
            String requiredScope = properties.effectiveRequiredScope();
            if (!claims.scopes().contains(requiredScope)) {
                return Optional.empty();
            }
            OAuthGrant grant = grantStore.findById(claims.tenantId(), claims.grantId()).orElse(null);
            if (grant == null
                    || !grant.userId().equals(claims.userId())
                    || !grant.clientId().equals(claims.clientId())
                    || !"ACTIVE".equals(grant.status())
                    || grant.revokedAt() != null
                    || (grant.expiresAt() != null && !grant.expiresAt().isAfter(LocalDateTime.now()))) {
                return Optional.empty();
            }
            Map<String, Set<String>> resourceScopes = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> entry : claims.resourceScopes().entrySet()) {
                resourceScopes.put(entry.getKey(), Set.copyOf(entry.getValue()));
            }
            PrincipalContext principal = new PrincipalContext(
                    claims.tenantId(),
                    claims.userId(),
                    claims.audience(),
                    Set.copyOf(claims.scopes()),
                    resourceScopes,
                    false,
                    PrincipalContext.ActorType.AGENT
            );
            return Optional.of(new AuthenticatedAgent(principal, claims.clientId(),
                    String.valueOf(claims.grantId())));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }
}
