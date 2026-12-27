package com.cxl.ai.oauth.autoconfigure;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@AutoConfiguration
@ConditionalOnProperty(prefix = "cxl.ai.oauth", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AgentOAuthAutoConfiguration {
}
