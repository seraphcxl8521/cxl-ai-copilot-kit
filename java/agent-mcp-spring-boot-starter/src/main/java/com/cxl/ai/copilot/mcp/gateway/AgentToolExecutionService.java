package com.cxl.ai.copilot.mcp.gateway;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.mcp.autoconfigure.AgentMcpProperties;
import com.cxl.ai.copilot.mcp.security.AgentGrantActivityRecorder;
import com.cxl.ai.copilot.mcp.security.AgentTokenAuthenticator;
import com.cxl.ai.copilot.core.error.AiException;
import com.cxl.ai.copilot.core.principal.PrincipalContext;
import com.cxl.ai.copilot.core.security.AiAuditSink;
import com.cxl.ai.copilot.core.security.AiRateLimiter;
import com.cxl.ai.copilot.core.security.PiiSanitizer;
import com.cxl.ai.copilot.core.tool.AiTool;
import com.cxl.ai.copilot.core.tool.AiToolChannel;
import com.cxl.ai.copilot.core.tool.AiToolContext;
import com.cxl.ai.copilot.core.tool.AiToolRegistry;
import com.cxl.ai.copilot.core.tool.PaginationGuard;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class AgentToolExecutionService {

    private static final String DEFAULT_CLIENT_ID = "internal";
    private static final int MAX_ARGS_SUMMARY_LENGTH = 300;

    private final AgentMcpProperties properties;
    private final AiToolRegistry toolRegistry;
    private final PiiSanitizer piiSanitizer;
    private final AiRateLimiter rateLimiter;
    private final AiAuditSink auditSink;
    private final ObjectMapper objectMapper;
    private final AgentGrantActivityRecorder grantActivityRecorder;

    public AgentToolExecutionService(AgentMcpProperties properties,
                                     AiToolRegistry toolRegistry,
                                     PiiSanitizer piiSanitizer,
                                     AiRateLimiter rateLimiter,
                                     AiAuditSink auditSink,
                                     ObjectMapper objectMapper,
                                     AgentGrantActivityRecorder grantActivityRecorder) {
        this.properties = properties;
        this.toolRegistry = toolRegistry;
        this.piiSanitizer = piiSanitizer;
        this.rateLimiter = rateLimiter;
        this.auditSink = auditSink;
        this.objectMapper = objectMapper;
        this.grantActivityRecorder = grantActivityRecorder;
    }

    public List<AiTool> listVisibleTools(AgentTokenAuthenticator.AuthenticatedAgent agent) {
        PrincipalContext principal = requireAgent(agent);
        return toolRegistry.visibleTools(principal, AiToolChannel.MCP);
    }

    public ToolExecutionResult invoke(AgentTokenAuthenticator.AuthenticatedAgent agent,
                                      String toolName, Map<String, Object> arguments) {
        long startedAt = System.nanoTime();
        if (!properties.isEnabled()) {
            throw AiException.forbidden("Agent gateway is disabled");
        }
        PrincipalContext principal = requireAgent(agent);
        String clientId = resolveClientId(agent);
        String grantId = agent.grantId();
        Map<String, Object> safeArguments = arguments == null ? Map.of() : arguments;

        AiRateLimiter.Decision minute = rateLimiter.tryAcquire(
                "agent:min:" + principal.tenantId() + ":" + principal.userId() + ":" + clientId,
                properties.getRateLimit().getPerMinute(), 60);
        if (!minute.allowed()) {
            recordAudit(principal, toolName, clientId, safeArguments, false, elapsedMs(startedAt));
            throw new AgentRateLimitException(minute.retryAfterSeconds(),
                    "Agent tool per-minute rate limit exceeded; retry after "
                            + minute.retryAfterSeconds() + " seconds");
        }
        AiRateLimiter.Decision day = rateLimiter.tryAcquire(
                "agent:day:" + principal.tenantId() + ":" + principal.userId() + ":" + clientId,
                properties.getRateLimit().getPerDay(), 86400);
        if (!day.allowed()) {
            recordAudit(principal, toolName, clientId, safeArguments, false, elapsedMs(startedAt));
            throw new AgentRateLimitException(day.retryAfterSeconds(),
                    "Agent tool daily rate limit exceeded; retry after "
                            + day.retryAfterSeconds() + " seconds");
        }

        try {
            if (safeArguments.containsKey("page") || safeArguments.containsKey("size")) {
                PaginationGuard.resolve(safeArguments);
            }
        } catch (RuntimeException ex) {
            recordAudit(principal, toolName, clientId, safeArguments, false, elapsedMs(startedAt));
            throw ex;
        }

        AiTool tool = toolRegistry.find(toolName).orElse(null);
        if (tool == null) {
            recordAudit(principal, toolName, clientId, safeArguments, false, elapsedMs(startedAt));
            throw AiException.notFound("Agent tool not found: " + toolName);
        }
        if (toolRegistry.findVisible(toolName, principal, AiToolChannel.MCP).isEmpty()) {
            recordAudit(principal, toolName, clientId, safeArguments, false, elapsedMs(startedAt));
            throw AiException.forbidden("Agent tool is not permitted: " + toolName);
        }

        AiToolContext context = new AiToolContext(principal, AiToolChannel.MCP, clientId, grantId);
        Object rawResult;
        try {
            rawResult = tool.execute(context, safeArguments);
        } catch (RuntimeException ex) {
            recordAudit(principal, toolName, clientId, safeArguments, false, elapsedMs(startedAt));
            touchGrant(principal.tenantId(), grantId);
            throw ex;
        }
        if (rawResult == null) {
            recordAudit(principal, toolName, clientId, safeArguments, false, elapsedMs(startedAt));
            touchGrant(principal.tenantId(), grantId);
            return ToolExecutionResult.failure("Agent tool returned no result");
        }
        ToolExecutionResult sanitized;
        if (rawResult instanceof ToolExecutionResult provided) {
            sanitized = new ToolExecutionResult(
                    provided.success(),
                    provided.message() == null ? null : piiSanitizer.sanitizeText(provided.message()),
                    piiSanitizer.sanitize(provided.data()));
        } else {
            sanitized = ToolExecutionResult.ok(piiSanitizer.sanitize(rawResult));
        }
        recordAudit(principal, toolName, clientId, safeArguments, sanitized.success(), elapsedMs(startedAt));
        touchGrant(principal.tenantId(), grantId);
        return sanitized;
    }

    private PrincipalContext requireAgent(AgentTokenAuthenticator.AuthenticatedAgent agent) {
        if (agent == null || agent.principal() == null) {
            throw AiException.unauthorized("Missing authenticated agent");
        }
        if (agent.principal().actorType() != PrincipalContext.ActorType.AGENT) {
            throw AiException.unauthorized("Token is not an Agent token");
        }
        return agent.principal();
    }

    private String resolveClientId(AgentTokenAuthenticator.AuthenticatedAgent agent) {
        String clientId = agent == null ? null : agent.clientId();
        return clientId == null || clientId.isBlank() ? DEFAULT_CLIENT_ID : clientId;
    }

    private void touchGrant(String tenantId, String grantId) {
        if (grantId == null || grantId.isBlank() || grantActivityRecorder == null) {
            return;
        }
        grantActivityRecorder.touchGrant(tenantId, grantId);
    }

    private void recordAudit(PrincipalContext principal, String toolName, String clientId,
                             Map<String, Object> arguments, boolean success, long latencyMs) {
        String action = "AGENT_TOOL_" + (toolName == null || toolName.isBlank()
                ? "UNKNOWN" : toolName.trim().toUpperCase(Locale.ROOT));
        Map<String, Object> sanitizedArguments = piiSanitizer.sanitizeMap(arguments);
        String argumentsJson = toJson(sanitizedArguments);
        if (argumentsJson.length() > MAX_ARGS_SUMMARY_LENGTH) {
            argumentsJson = argumentsJson.substring(0, MAX_ARGS_SUMMARY_LENGTH) + "...";
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("clientId", clientId);
        metadata.put("result", success ? "SUCCESS" : "FAIL");
        metadata.put("args", argumentsJson);
        auditSink.record(principal, action, "AGENT_TOOL", success, latencyMs, metadata);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            return String.valueOf(value);
        }
    }

    private long elapsedMs(long startedAt) {
        return (System.nanoTime() - startedAt) / 1_000_000L;
    }
}
