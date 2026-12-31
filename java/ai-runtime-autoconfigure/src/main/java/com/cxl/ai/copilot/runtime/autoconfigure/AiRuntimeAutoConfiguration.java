package com.cxl.ai.copilot.runtime.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.core.principal.PrincipalResolver;
import com.cxl.ai.copilot.core.security.AiAuditSink;
import com.cxl.ai.copilot.core.security.AiRateLimiter;
import com.cxl.ai.copilot.core.security.EphemeralStateStore;
import com.cxl.ai.copilot.core.security.InMemoryEphemeralStateStore;
import com.cxl.ai.copilot.core.security.InMemoryRateLimiter;
import com.cxl.ai.copilot.core.security.PiiSanitizer;
import com.cxl.ai.copilot.core.support.DefaultIdGenerator;
import com.cxl.ai.copilot.core.support.IdGenerator;
import com.cxl.ai.copilot.core.tool.AiTool;
import com.cxl.ai.copilot.core.tool.AiToolRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.util.Optional;

/**
 * 公共运行时自动配置：集中注册跨 Starter 共享的基础 Bean，避免各 Starter 重复定义。
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration",
        "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration",
        "org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration"
})
@EnableConfigurationProperties(AiRuntimeProperties.class)
public class AiRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ObjectMapper aiObjectMapper() {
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
    public EphemeralStateStore ephemeralStateStore() {
        return new InMemoryEphemeralStateStore();
    }

    @Bean
    @ConditionalOnMissingBean
    public IdGenerator idGenerator(AiRuntimeProperties properties) {
        return new DefaultIdGenerator(properties.getNodeId(), System::currentTimeMillis);
    }

    @Bean
    @ConditionalOnMissingBean
    public PrincipalResolver principalResolver() {
        return Optional::empty;
    }

    @Bean
    @ConditionalOnMissingBean
    public AiToolRegistry aiToolRegistry(ObjectProvider<AiTool> tools) {
        return new AiToolRegistry(tools.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean
    public AiAuditSink aiAuditSink() {
        return (principal, action, target, success, latencyMs, metadata) -> {
        };
    }
}
