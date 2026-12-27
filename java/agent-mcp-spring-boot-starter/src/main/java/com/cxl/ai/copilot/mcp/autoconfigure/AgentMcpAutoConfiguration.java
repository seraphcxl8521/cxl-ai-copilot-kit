package com.cxl.ai.copilot.mcp.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.core.security.AiAuditSink;
import com.cxl.ai.copilot.core.security.AiRateLimiter;
import com.cxl.ai.copilot.core.security.InMemoryRateLimiter;
import com.cxl.ai.copilot.core.security.PiiSanitizer;
import com.cxl.ai.copilot.core.tool.AiTool;
import com.cxl.ai.copilot.core.tool.AiToolRegistry;
import com.cxl.ai.copilot.mcp.gateway.AgentGatewayExceptionHandler;
import com.cxl.ai.copilot.mcp.gateway.AgentToolExecutionService;
import com.cxl.ai.copilot.mcp.mcp.McpStreamableHttpController;
import com.cxl.ai.copilot.mcp.security.AgentGrantActivityRecorder;
import com.cxl.ai.copilot.mcp.security.AgentTokenAuthenticator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.util.Optional;

@AutoConfiguration(after = JacksonAutoConfiguration.class)
@EnableConfigurationProperties(AgentMcpProperties.class)
@ConditionalOnProperty(prefix = "cxl.ai.mcp", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AgentMcpAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ObjectMapper mcpObjectMapper() {
        return new ObjectMapper().findAndRegisterModules();
    }

    @Bean
    @ConditionalOnMissingBean
    public PiiSanitizer piiSanitizer(ObjectMapper objectMapper) {
        return new PiiSanitizer(objectMapper);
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
    public AgentGrantActivityRecorder agentGrantActivityRecorder() {
        return (tenantId, grantId) -> {
        };
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentTokenAuthenticator agentTokenAuthenticator() {
        return token -> Optional.empty();
    }

    @Bean
    @ConditionalOnMissingBean
    public AiToolRegistry aiToolRegistry(ObjectProvider<AiTool> tools) {
        return new AiToolRegistry(tools.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentToolExecutionService agentToolExecutionService(AgentMcpProperties properties,
                                                               AiToolRegistry toolRegistry,
                                                               PiiSanitizer piiSanitizer,
                                                               AiRateLimiter rateLimiter,
                                                               AiAuditSink auditSink,
                                                               ObjectMapper objectMapper,
                                                               AgentGrantActivityRecorder grantActivityRecorder) {
        return new AgentToolExecutionService(properties, toolRegistry, piiSanitizer, rateLimiter,
                auditSink, objectMapper, grantActivityRecorder);
    }

    @Bean
    @ConditionalOnMissingBean
    public McpStreamableHttpController mcpStreamableHttpController(AgentToolExecutionService executionService,
                                                                   AgentMcpProperties properties,
                                                                   ObjectMapper objectMapper,
                                                                   AgentTokenAuthenticator tokenAuthenticator) {
        return new McpStreamableHttpController(executionService, properties, objectMapper, tokenAuthenticator);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentGatewayExceptionHandler agentGatewayExceptionHandler() {
        return new AgentGatewayExceptionHandler();
    }
}
