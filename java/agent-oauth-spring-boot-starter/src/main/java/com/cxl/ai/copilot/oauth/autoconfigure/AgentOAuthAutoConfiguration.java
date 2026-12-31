package com.cxl.ai.copilot.oauth.autoconfigure;

import com.cxl.ai.copilot.core.security.AiAuditSink;
import com.cxl.ai.copilot.core.security.AiRateLimiter;
import com.cxl.ai.copilot.core.security.EphemeralStateStore;
import com.cxl.ai.copilot.core.support.IdGenerator;
import com.cxl.ai.copilot.mcp.autoconfigure.AgentMcpAutoConfiguration;
import com.cxl.ai.copilot.mcp.security.AgentGrantActivityRecorder;
import com.cxl.ai.copilot.mcp.security.AgentTokenAuthenticator;
import com.cxl.ai.copilot.oauth.api.AgentGrantController;
import com.cxl.ai.copilot.oauth.api.OAuthAuthorizationController;
import com.cxl.ai.copilot.oauth.api.OAuthDcrController;
import com.cxl.ai.copilot.oauth.api.OAuthDiscoveryController;
import com.cxl.ai.copilot.oauth.scope.ResourceScopeCatalogProvider;
import com.cxl.ai.copilot.oauth.scope.WorkspaceMetaProvider;
import com.cxl.ai.copilot.oauth.security.AgentJwtTokenCodec;
import com.cxl.ai.copilot.oauth.security.DefaultAgentTokenAuthenticator;
import com.cxl.ai.copilot.oauth.service.OAuthAuthorizationService;
import com.cxl.ai.copilot.oauth.service.OAuthDcrService;
import com.cxl.ai.copilot.oauth.store.OAuthClientStore;
import com.cxl.ai.copilot.oauth.store.OAuthGrantStore;
import com.cxl.ai.copilot.runtime.autoconfigure.AiRuntimeAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import java.time.LocalDateTime;
import java.util.Map;

@AutoConfiguration(before = AgentMcpAutoConfiguration.class, after = AiRuntimeAutoConfiguration.class,
        afterName = {
                "org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration",
                "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration",
                "org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration",
                "org.springframework.boot.autoconfigure.jdbc.JdbcClientAutoConfiguration",
                "org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration"
        })
@Import({OAuthJdbcStoreConfiguration.class, OAuthInMemoryStoreConfiguration.class})
@EnableConfigurationProperties(AgentOAuthProperties.class)
@ConditionalOnProperty(prefix = "cxl.ai.oauth", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AgentOAuthAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ResourceScopeCatalogProvider resourceScopeCatalogProvider() {
        return principal -> Map.of();
    }

    @Bean
    @ConditionalOnMissingBean
    public WorkspaceMetaProvider workspaceMetaProvider() {
        return principal -> new WorkspaceMetaProvider.WorkspaceMeta(principal.tenantId());
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentJwtTokenCodec agentJwtTokenCodec(AgentOAuthProperties properties) {
        return new AgentJwtTokenCodec(properties.getJwtSecret(), properties.getIssuer(),
                properties.getJwtClockSkewSeconds());
    }

    @Bean
    @ConditionalOnMissingBean
    public OAuthAuthorizationService oauthAuthorizationService(AgentOAuthProperties properties,
                                                               OAuthClientStore clientStore,
                                                               OAuthGrantStore grantStore,
                                                               EphemeralStateStore stateStore,
                                                               ResourceScopeCatalogProvider scopeCatalog,
                                                               WorkspaceMetaProvider workspaceMetaProvider,
                                                               AgentJwtTokenCodec tokenCodec,
                                                               IdGenerator idGenerator,
                                                               com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        return new OAuthAuthorizationService(properties, clientStore, grantStore, stateStore,
                scopeCatalog, workspaceMetaProvider, tokenCodec, idGenerator, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public OAuthDcrService oauthDcrService(AgentOAuthProperties properties, OAuthClientStore clientStore,
                                           IdGenerator idGenerator) {
        return new OAuthDcrService(properties, clientStore, idGenerator);
    }

    @Bean
    @ConditionalOnMissingBean
    public OAuthDiscoveryController oauthDiscoveryController(AgentOAuthProperties properties) {
        return new OAuthDiscoveryController(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public OAuthAuthorizationController oauthAuthorizationController(OAuthAuthorizationService service,
                                                                     AgentOAuthProperties properties,
                                                                     com.cxl.ai.copilot.core.principal.PrincipalResolver principalResolver,
                                                                     com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        return new OAuthAuthorizationController(service, properties, principalResolver, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public OAuthDcrController oauthDcrController(OAuthDcrService dcrService, AgentOAuthProperties properties,
                                                 AiRateLimiter rateLimiter) {
        return new OAuthDcrController(dcrService, properties, rateLimiter);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentGrantController agentGrantController(OAuthAuthorizationService service,
                                                     AiAuditSink auditSink,
                                                     com.cxl.ai.copilot.core.principal.PrincipalResolver principalResolver,
                                                     AgentOAuthProperties properties) {
        return new AgentGrantController(service, auditSink, principalResolver, properties);
    }

    @Bean
    @ConditionalOnMissingBean(AgentTokenAuthenticator.class)
    public AgentTokenAuthenticator defaultAgentTokenAuthenticator(AgentOAuthProperties properties,
                                                                  AgentJwtTokenCodec tokenCodec,
                                                                  OAuthGrantStore grantStore) {
        return new DefaultAgentTokenAuthenticator(properties, tokenCodec, grantStore);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentGrantActivityRecorder agentGrantActivityRecorder(OAuthGrantStore grantStore) {
        return (tenantId, grantId) -> {
            try {
                grantStore.touchLastUsed(tenantId, Long.parseLong(grantId), LocalDateTime.now());
            } catch (NumberFormatException ignored) {
                // 非法授权 ID 直接忽略。
            }
        };
    }
}
