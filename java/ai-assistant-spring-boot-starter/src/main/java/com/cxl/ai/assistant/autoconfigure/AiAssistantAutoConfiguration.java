package com.cxl.ai.assistant.autoconfigure;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@AutoConfiguration
@EnableConfigurationProperties(AiAssistantProperties.class)
@ConditionalOnProperty(prefix = "cxl.ai.assistant", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AiAssistantAutoConfiguration {
}
