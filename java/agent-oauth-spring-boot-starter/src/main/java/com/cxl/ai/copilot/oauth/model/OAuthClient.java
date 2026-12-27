package com.cxl.ai.copilot.oauth.model;

import java.time.LocalDateTime;
import java.util.List;

public record OAuthClient(
        Long id,
        String tenantId,
        String clientId,
        String clientName,
        List<String> redirectUris,
        List<String> allowedScopes,
        boolean dcrRegistered,
        String status,
        String extraJson,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
    public OAuthClient {
        redirectUris = redirectUris == null ? List.of() : List.copyOf(redirectUris);
        allowedScopes = allowedScopes == null ? List.of() : List.copyOf(allowedScopes);
    }
}
