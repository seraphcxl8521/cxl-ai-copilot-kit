package com.cxl.ai.copilot.core.principal;

import java.util.Map;
import java.util.Set;

/**
 * 泛化主身份与数据范围上下文：兼容单租户（tenantId=default）与多租户多维度范围（store/shop/warehouse/dept）。
 */
public record PrincipalContext(
        String tenantId,
        String userId,
        String audience,
        Set<String> authorities,
        Map<String, Set<String>> resourceScopes,
        boolean superScope,
        ActorType actorType
) {
    public static final String DEFAULT_TENANT = "default";
    public static final String DEFAULT_AUDIENCE = "DEFAULT";

    public enum ActorType {
        HUMAN,
        AGENT
    }

    public PrincipalContext {
        tenantId = (tenantId == null || tenantId.isBlank()) ? DEFAULT_TENANT : tenantId;
        audience = (audience == null || audience.isBlank()) ? DEFAULT_AUDIENCE : audience;
        authorities = authorities == null ? Set.of() : Set.copyOf(authorities);
        resourceScopes = resourceScopes == null ? Map.of() : Map.copyOf(resourceScopes);
        actorType = actorType == null ? ActorType.HUMAN : actorType;
    }

    public boolean hasAuthority(String authority) {
        return superScope || (authority != null && authorities.contains(authority));
    }

    public Set<String> scopeValues(String dimension) {
        return resourceScopes.getOrDefault(dimension, Set.of());
    }
}
