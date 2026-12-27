package com.cxl.ai.mcp.autoconfigure;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@AutoConfiguration
@ConditionalOnProperty(prefix = "cxl.ai.mcp", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AgentMcpAutoConfiguration {
}
