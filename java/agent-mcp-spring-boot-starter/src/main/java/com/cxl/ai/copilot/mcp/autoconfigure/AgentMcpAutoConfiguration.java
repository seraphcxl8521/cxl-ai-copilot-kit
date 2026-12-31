package com.cxl.ai.copilot.mcp.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.core.security.AiAuditSink;
import com.cxl.ai.copilot.core.security.AiRateLimiter;
import com.cxl.ai.copilot.core.security.PiiSanitizer;
import com.cxl.ai.copilot.core.tool.AiToolRegistry;
import com.cxl.ai.copilot.mcp.gateway.AgentGatewayExceptionHandler;
import com.cxl.ai.copilot.mcp.gateway.AgentToolExecutionService;
import com.cxl.ai.copilot.mcp.mcp.McpStreamableHttpController;
import com.cxl.ai.copilot.mcp.security.AgentGrantActivityRecorder;
import com.cxl.ai.copilot.mcp.security.AgentTokenAuthenticator;
import com.cxl.ai.copilot.runtime.autoconfigure.AiRuntimeAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.util.Optional;

@AutoConfiguration(after = AiRuntimeAutoConfiguration.class, afterName = {
        "org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration",
        "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration",
        "org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration"
})
@EnableConfigurationProperties(AgentMcpProperties.class)
@ConditionalOnProperty(prefix = "cxl.ai.mcp", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AgentMcpAutoConfiguration {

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
