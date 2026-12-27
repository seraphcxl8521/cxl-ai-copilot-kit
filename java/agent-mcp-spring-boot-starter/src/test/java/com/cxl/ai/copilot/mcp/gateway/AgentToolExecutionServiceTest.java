package com.cxl.ai.copilot.mcp.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.core.error.AiException;
import com.cxl.ai.copilot.core.principal.PrincipalContext;
import com.cxl.ai.copilot.core.security.InMemoryRateLimiter;
import com.cxl.ai.copilot.core.security.PiiSanitizer;
import com.cxl.ai.copilot.core.tool.AiTool;
import com.cxl.ai.copilot.core.tool.AiToolChannel;
import com.cxl.ai.copilot.core.tool.AiToolContext;
import com.cxl.ai.copilot.core.tool.AiToolRegistry;
import com.cxl.ai.copilot.core.tool.AiToolRiskLevel;
import com.cxl.ai.copilot.mcp.autoconfigure.AgentMcpProperties;
import com.cxl.ai.copilot.mcp.security.AgentGrantActivityRecorder;
import com.cxl.ai.copilot.mcp.security.AgentTokenAuthenticator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentToolExecutionServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<String> touchedGrants = new ArrayList<>();
    private final List<AuditRecord> audits = new ArrayList<>();

    private AiTool tool(String name, AiToolRiskLevel risk, Set<AiToolChannel> channels,
                           List<String> authorities, java.util.function.Function<Map<String, Object>, Object> executor) {
        return new AiTool() {
            @Override
            public String name() { return name; }
            @Override
            public String title() { return name; }
            @Override
            public String description() { return name; }
            @Override
            public AiToolRiskLevel riskLevel() { return risk; }
            @Override
            public Set<AiToolChannel> channels() { return channels; }
            @Override
            public String inputSchemaJson() { return "{\"type\":\"object\"}"; }
            @Override
            public List<String> requiredAuthorities() { return authorities; }
            @Override
            public Object execute(AiToolContext context, Map<String, Object> arguments) {
                return executor.apply(arguments);
            }
        };
    }

    private AgentToolExecutionService service(AgentMcpProperties properties, List<AiTool> tools) {
        return new AgentToolExecutionService(
                properties,
                new AiToolRegistry(tools),
                new PiiSanitizer(objectMapper),
                new InMemoryRateLimiter(),
                (principal, action, target, success, latencyMs, metadata) ->
                        audits.add(new AuditRecord(principal, action, target, success, latencyMs, metadata)),
                objectMapper,
                (AgentGrantActivityRecorder) (tenantId, grantId) -> touchedGrants.add(tenantId + ":" + grantId));
    }

    private AgentTokenAuthenticator.AuthenticatedAgent agent(String audience, Set<String> authorities) {
        PrincipalContext principal = new PrincipalContext("t1", "u1", audience, authorities, Map.of(),
                false, PrincipalContext.ActorType.AGENT);
        return new AgentTokenAuthenticator.AuthenticatedAgent(principal, "client-a", "77");
    }

    @Test
    void filtersVisibleToolsByChannelAndAuthorities() {
        AgentMcpProperties properties = new AgentMcpProperties();
        AgentToolExecutionService service = service(properties, List.of(
                tool("public_tool", AiToolRiskLevel.L1_READ, Set.of(AiToolChannel.MCP), List.of(), args -> Map.of("ok", true)),
                tool("admin_tool", AiToolRiskLevel.L1_READ, Set.of(AiToolChannel.MCP), List.of("ADMIN"), args -> Map.of()),
                tool("assistant_tool", AiToolRiskLevel.L0_DOC, Set.of(AiToolChannel.ASSISTANT), List.of(), args -> Map.of())));

        assertEquals(List.of("public_tool"), service.listVisibleTools(agent("TENANT", Set.of()))
                .stream().map(AiTool::name).toList());
        assertEquals(List.of("public_tool", "admin_tool"), service.listVisibleTools(agent("TENANT", Set.of("ADMIN")))
                .stream().map(AiTool::name).toList());
    }

    @Test
    void invokeSanitizesArgumentsAndResultAndAuditsWithGrantTouch() {
        AgentMcpProperties properties = new AgentMcpProperties();
        AgentToolExecutionService service = service(properties, List.of(
                tool("customer_scan", AiToolRiskLevel.L1_READ, Set.of(AiToolChannel.MCP), List.of(),
                        args -> Map.of(
                                "customerMobile", "13812341234",
                                "idCardNo", "110101199001011234",
                                "summary", "联系客户 13912345678"))));

        ToolExecutionResult result = service.invoke(agent("TENANT", Set.of()), "customer_scan",
                Map.of("mobile", "13812341234", "keyword", "王"));
        assertTrue(result.success());
        String serialized = String.valueOf(result.data());
        assertTrue(serialized.contains("138****1234"));
        assertTrue(serialized.contains("1101**********1234"));
        assertFalse(serialized.contains("13812341234"));
        assertFalse(serialized.contains("110101199001011234"));
        assertEquals(List.of("t1:77"), touchedGrants);
        assertEquals(1, audits.size());
        AuditRecord audit = audits.get(0);
        assertEquals("AGENT_TOOL_CUSTOMER_SCAN", audit.action());
        assertTrue(audit.success());
        assertTrue(String.valueOf(audit.metadata()).contains("138****1234"));
        assertFalse(String.valueOf(audit.metadata()).contains("13812341234"));
    }

    @Test
    void rejectsMissingForbiddenOversizedPageAndRateLimitedCalls() {
        AgentMcpProperties properties = new AgentMcpProperties();
        properties.getRateLimit().setPerMinute(10);
        properties.getRateLimit().setPerDay(100);
        AgentToolExecutionService service = service(properties, List.of(
                tool("ping", AiToolRiskLevel.L1_READ, Set.of(AiToolChannel.MCP), List.of(), args -> Map.of("ok", true)),
                tool("gm_tool", AiToolRiskLevel.L1_READ, Set.of(AiToolChannel.MCP), List.of("ADMIN"), args -> Map.of())));

        AiException missing = assertThrows(AiException.class,
                () -> service.invoke(agent("TENANT", Set.of()), "absent", Map.of()));
        assertEquals(404, missing.getCode());
        AiException forbidden = assertThrows(AiException.class,
                () -> service.invoke(agent("TENANT", Set.of()), "gm_tool", Map.of()));
        assertEquals(403, forbidden.getCode());
        AiException pagination = assertThrows(AiException.class,
                () -> service.invoke(agent("TENANT", Set.of()), "ping", Map.of("size", 100)));
        assertEquals(400, pagination.getCode());

        assertTrue(service.invoke(agent("TENANT", Set.of()), "ping", Map.of()).success());
        properties.getRateLimit().setPerMinute(1);
        assertThrows(AgentRateLimitException.class,
                () -> service.invoke(agent("TENANT", Set.of()), "ping", Map.of()));
        assertTrue(audits.size() >= 5);
        assertTrue(audits.stream().anyMatch(audit -> !audit.success()));
    }

    private record AuditRecord(PrincipalContext principal, String action, String target,
                               boolean success, long latencyMs, Map<String, Object> metadata) {
    }
}
