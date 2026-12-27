package com.cxl.ai.copilot.oauth.model;

import java.util.List;
import java.util.Map;

public final class OAuthModels {

    private OAuthModels() {
    }

    public record AuthorizeRequest(
            String responseType,
            String clientId,
            String redirectUri,
            String scope,
            String state,
            String codeChallenge,
            String codeChallengeMethod
    ) {
    }

    public record AuthorizeDecisionRequest(
            String clientId,
            String redirectUri,
            String scope,
            String state,
            String codeChallenge,
            String codeChallengeMethod,
            boolean approved,
            Map<String, List<String>> resourceScopes
    ) {
    }

    public record AuthorizeDecisionResponse(
            boolean approved,
            String redirectUrl,
            String code,
            String state,
            String error,
            String errorDescription
    ) {
    }

    public record GrantView(
            long id,
            String clientId,
            String clientName,
            List<String> scopes,
            Map<String, List<String>> resourceScopes,
            String status,
            String createdAt,
            String lastUsedAt,
            String revokedAt,
            String expiresAt
    ) {
    }

    public record ResourceScopeOption(
            String dimension,
            String value,
            String label
    ) {
    }

    public record ConsentContext(
            String clientId,
            String clientName,
            String workspaceName,
            List<String> scopes,
            Map<String, List<ResourceScopeOption>> resourceScopeOptions,
            Map<String, List<String>> defaultResourceScopes,
            String state,
            String redirectUri
    ) {
    }

    public record DcrRequest(
            String clientName,
            List<String> redirectUris,
            List<String> grantTypes,
            List<String> responseTypes,
            String tokenEndpointAuthMethod,
            String scope
    ) {
    }

    public record DcrResponse(
            String clientId,
            String clientName,
            List<String> redirectUris,
            List<String> grantTypes,
            List<String> responseTypes,
            String tokenEndpointAuthMethod,
            String scope
    ) {
    }
}
