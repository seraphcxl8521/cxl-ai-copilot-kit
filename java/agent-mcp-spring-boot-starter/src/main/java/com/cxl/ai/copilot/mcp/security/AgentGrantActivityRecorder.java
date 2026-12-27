package com.cxl.ai.copilot.mcp.security;

@FunctionalInterface
public interface AgentGrantActivityRecorder {
    void touchGrant(String tenantId, String grantId);
}
