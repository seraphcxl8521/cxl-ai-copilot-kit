package com.cxl.ai.copilot.core.tool;

import com.cxl.ai.copilot.core.principal.PrincipalContext;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 统一 Tool SPI：业务项目写一次实现，可同时按策略暴露给应用内助手与外部 MCP 网关。
 */
public interface AiTool {
    String name();

    String title();

    String description();

    AiToolRiskLevel riskLevel();

    default Set<AiToolChannel> channels() {
        return Set.of(AiToolChannel.MCP);
    }

    String inputSchemaJson();

    default List<String> requiredAuthorities() {
        return List.of();
    }

    default boolean isVisibleTo(PrincipalContext principal) {
        if (principal == null) {
            return false;
        }
        return requiredAuthorities().stream().allMatch(principal::hasAuthority);
    }

    Object execute(AiToolContext context, Map<String, Object> arguments);
}
