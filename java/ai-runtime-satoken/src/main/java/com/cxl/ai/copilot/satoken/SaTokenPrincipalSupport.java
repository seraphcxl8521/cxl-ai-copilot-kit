package com.cxl.ai.copilot.satoken;

import cn.dev33.satoken.stp.StpUtil;
import com.cxl.ai.copilot.core.principal.PrincipalContext;
import com.cxl.ai.copilot.core.principal.PrincipalResolver;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Sa-Token 登录上下文到 PrincipalContext 的轻量桥接。
 */
public class SaTokenPrincipalSupport implements PrincipalResolver {

    public record PrincipalAttributes(
            String tenantId,
            String userId,
            String audience,
            Set<String> authorities,
            Map<String, Set<String>> resourceScopes,
            boolean superScope,
            PrincipalContext.ActorType actorType
    ) {
    }

    @FunctionalInterface
    public interface AttributeResolver {
        PrincipalAttributes resolve(String loginId);
    }

    private final AttributeResolver attributeResolver;
    private final String defaultTenantId;

    public SaTokenPrincipalSupport(AttributeResolver attributeResolver) {
        this(attributeResolver, PrincipalContext.DEFAULT_TENANT);
    }

    public SaTokenPrincipalSupport(AttributeResolver attributeResolver, String defaultTenantId) {
        this.attributeResolver = attributeResolver;
        this.defaultTenantId = defaultTenantId == null || defaultTenantId.isBlank()
                ? PrincipalContext.DEFAULT_TENANT : defaultTenantId;
    }

    @Override
    public Optional<PrincipalContext> resolveCurrent() {
        Object loginId;
        try {
            loginId = StpUtil.getLoginIdDefaultNull();
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
        if (loginId == null) {
            return Optional.empty();
        }
        return toPrincipal(String.valueOf(loginId));
    }

    public Optional<PrincipalContext> toPrincipal(String loginId) {
        if (loginId == null || loginId.isBlank()) {
            return Optional.empty();
        }
        PrincipalAttributes attributes = attributeResolver == null ? null : attributeResolver.resolve(loginId);
        if (attributes == null) {
            return Optional.of(buildPrincipal(loginId, defaultTenantId, null, Set.of(), Map.of(), false,
                    PrincipalContext.ActorType.HUMAN));
        }
        return Optional.of(buildPrincipal(
                attributes.userId() == null || attributes.userId().isBlank() ? loginId : attributes.userId(),
                attributes.tenantId() == null || attributes.tenantId().isBlank()
                        ? defaultTenantId : attributes.tenantId(),
                attributes.audience(),
                attributes.authorities(),
                attributes.resourceScopes(),
                attributes.superScope(),
                attributes.actorType()
        ));
    }

    public static PrincipalContext buildPrincipal(
            String userId,
            String tenantId,
            String audience,
            Set<String> authorities,
            Map<String, Set<String>> resourceScopes,
            boolean superScope,
            PrincipalContext.ActorType actorType
    ) {
        return new PrincipalContext(
                tenantId == null || tenantId.isBlank() ? PrincipalContext.DEFAULT_TENANT : tenantId,
                userId,
                audience == null || audience.isBlank() ? PrincipalContext.DEFAULT_AUDIENCE : audience,
                authorities == null ? Set.of() : authorities,
                resourceScopes == null ? Map.of() : resourceScopes,
                superScope,
                actorType == null ? PrincipalContext.ActorType.HUMAN : actorType
        );
    }
}
