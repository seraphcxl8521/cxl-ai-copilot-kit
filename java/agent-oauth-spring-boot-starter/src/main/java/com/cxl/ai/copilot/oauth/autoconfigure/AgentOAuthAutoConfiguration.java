package com.cxl.ai.copilot.oauth.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.core.principal.PrincipalResolver;
import com.cxl.ai.copilot.core.security.AiAuditSink;
import com.cxl.ai.copilot.core.security.AiRateLimiter;
import com.cxl.ai.copilot.core.security.EphemeralStateStore;
import com.cxl.ai.copilot.core.security.InMemoryEphemeralStateStore;
import com.cxl.ai.copilot.core.security.InMemoryRateLimiter;
import com.cxl.ai.copilot.core.support.DefaultIdGenerator;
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
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

@AutoConfiguration(before = AgentMcpAutoConfiguration.class, after = JacksonAutoConfiguration.class,
        afterName = "org.springframework.boot.autoconfigure.jdbc.JdbcClientAutoConfiguration")
@Import({OAuthJdbcStoreConfiguration.class, OAuthInMemoryStoreConfiguration.class})
@EnableConfigurationProperties(AgentOAuthProperties.class)
@ConditionalOnProperty(prefix = "cxl.ai.oauth", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AgentOAuthAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ObjectMapper oauthObjectMapper() {
        return new ObjectMapper().findAndRegisterModules();
    }

    @Bean
    @ConditionalOnMissingBean
    public AiRateLimiter aiRateLimiter() {
        return new InMemoryRateLimiter();
    }

    @Bean
    @ConditionalOnMissingBean
    public AiAuditSink aiAuditSink() {
        return (principal, action, target, success, latencyMs, metadata) -> {
        };
    }

    @Bean
    @ConditionalOnMissingBean
    public EphemeralStateStore ephemeralStateStore() {
        return new InMemoryEphemeralStateStore();
    }

    @Bean
    @ConditionalOnMissingBean
    public IdGenerator idGenerator() {
        return new DefaultIdGenerator();
    }

    @Bean
    @ConditionalOnMissingBean
    public PrincipalResolver principalResolver() {
        return Optional::empty;
    }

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
        return new AgentJwtTokenCodec(properties.getJwtSecret());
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
                                                               ObjectMapper objectMapper) {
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
                                                                     PrincipalResolver principalResolver,
                                                                     ObjectMapper objectMapper) {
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
                                                     PrincipalResolver principalResolver) {
        return new AgentGrantController(service, auditSink, principalResolver);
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
