package com.cxl.ai.copilot.core.security;

import com.cxl.ai.copilot.core.principal.PrincipalContext;

import java.util.Map;

@FunctionalInterface
public interface AiAuditSink {
    void record(PrincipalContext principal, String action, String target, boolean success,
                long latencyMs, Map<String, Object> metadata);
}
