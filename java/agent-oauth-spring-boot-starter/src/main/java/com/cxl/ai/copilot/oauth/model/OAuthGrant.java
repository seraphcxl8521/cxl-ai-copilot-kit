package com.cxl.ai.copilot.oauth.model;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record OAuthGrant(
        Long id,
        String tenantId,
        String userId,
        String clientId,
        List<String> scopes,
        Map<String, List<String>> resourceScopes,
        String refreshTokenHash,
        String status,
        LocalDateTime expiresAt,
        LocalDateTime lastUsedAt,
        LocalDateTime revokedAt,
        String extraJson,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
    public OAuthGrant {
        scopes = scopes == null ? List.of() : List.copyOf(scopes);
        Map<String, List<String>> copied = new LinkedHashMap<>();
        if (resourceScopes != null) {
            resourceScopes.forEach((key, value) ->
                    copied.put(key, value == null ? List.of() : List.copyOf(value)));
        }
        resourceScopes = Map.copyOf(copied);
    }
}
