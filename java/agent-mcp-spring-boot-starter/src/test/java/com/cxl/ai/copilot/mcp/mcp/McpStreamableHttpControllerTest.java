package com.cxl.ai.copilot.mcp.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.core.principal.PrincipalContext;
import com.cxl.ai.copilot.core.security.InMemoryRateLimiter;
import com.cxl.ai.copilot.core.security.PiiSanitizer;
import com.cxl.ai.copilot.core.tool.AiTool;
import com.cxl.ai.copilot.core.tool.AiToolChannel;
import com.cxl.ai.copilot.core.tool.AiToolContext;
import com.cxl.ai.copilot.core.tool.AiToolRegistry;
import com.cxl.ai.copilot.core.tool.AiToolRiskLevel;
import com.cxl.ai.copilot.mcp.autoconfigure.AgentMcpProperties;
import com.cxl.ai.copilot.mcp.gateway.AgentToolExecutionService;
import com.cxl.ai.copilot.mcp.security.AgentTokenAuthenticator;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpStreamableHttpControllerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private AgentMcpProperties properties;
    private McpStreamableHttpController controller;

    @BeforeEach
    void setUp() {
        properties = new AgentMcpProperties();
        properties.setServerName("test-mcp");
        properties.setServerVersion("2.0.0");
        AiTool scanTool = new AiTool() {
            @Override
            public String name() { return "scan_customer"; }
            @Override
            public String title() { return "查询客户"; }
            @Override
            public String description() { return "查询客户摘要"; }
            @Override
            public AiToolRiskLevel riskLevel() { return AiToolRiskLevel.L1_READ; }
            @Override
            public Set<AiToolChannel> channels() { return Set.of(AiToolChannel.MCP); }
            @Override
            public String inputSchemaJson() { return "{\"type\":\"object\"}"; }
            @Override
            public Object execute(AiToolContext context, Map<String, Object> arguments) {
                return Map.of("customerMobile", "13812341234", "summary", "联系电话 13912345678");
            }
        };
        AiTool assistantTool = new AiTool() {
            @Override
            public String name() { return "assistant_only"; }
            @Override
            public String title() { return "助手工具"; }
            @Override
            public String description() { return "仅助手"; }
            @Override
            public AiToolRiskLevel riskLevel() { return AiToolRiskLevel.L0_DOC; }
            @Override
            public Set<AiToolChannel> channels() { return Set.of(AiToolChannel.ASSISTANT); }
            @Override
            public String inputSchemaJson() { return "{\"type\":\"object\"}"; }
            @Override
            public Object execute(AiToolContext context, Map<String, Object> arguments) {
                return Map.of();
            }
        };
        AgentToolExecutionService executionService = new AgentToolExecutionService(
                properties,
                new AiToolRegistry(List.of(scanTool, assistantTool)),
                new PiiSanitizer(objectMapper),
                new InMemoryRateLimiter(),
                (principal, action, target, success, latencyMs, metadata) -> {
                },
                objectMapper,
                (tenantId, grantId) -> {
                });
        PrincipalContext agentPrincipal = new PrincipalContext(
                "t1", "u1", "TENANT", Set.of("AGENT_READ"), Map.of("region", Set.of("r1")),
                false, PrincipalContext.ActorType.AGENT);
        AgentTokenAuthenticator authenticator = token -> "valid-token".equals(token)
                ? Optional.of(new AgentTokenAuthenticator.AuthenticatedAgent(agentPrincipal, "client-a", "77"))
                : Optional.empty();
        controller = new McpStreamableHttpController(executionService, properties, objectMapper, authenticator);
    }

    private McpSchema.JSONRPCResponse post(String body) {
        ResponseEntity<?> response = controller.handlePost(body, "application/json", "Bearer valid-token");
        assertEquals(HttpStatus.OK, response.getStatusCode());
        return assertInstanceOf(McpSchema.JSONRPCResponse.class, response.getBody());
    }

    @Test
    void initializePingAndToolsListFollowMcpProtocol() {
        McpSchema.JSONRPCResponse initResponse = post("""
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"c","version":"1"}}}
                """);
        McpSchema.InitializeResult init = assertInstanceOf(McpSchema.InitializeResult.class, initResponse.result());
        assertEquals("test-mcp", init.serverInfo().name());
        assertEquals("2.0.0", init.serverInfo().version());
        assertEquals(McpSchema.METHOD_INITIALIZE, McpSchema.METHOD_INITIALIZE);

        McpSchema.JSONRPCResponse pingResponse = post("""
                {"jsonrpc":"2.0","id":2,"method":"ping"}
                """);
        assertTrue(pingResponse.error() == null);
        assertInstanceOf(Map.class, pingResponse.result());

        McpSchema.JSONRPCResponse listResponse = post("""
                {"jsonrpc":"2.0","id":3,"method":"tools/list"}
                """);
        McpSchema.ListToolsResult list = assertInstanceOf(McpSchema.ListToolsResult.class, listResponse.result());
        assertEquals(1, list.tools().size());
        assertEquals("scan_customer", list.tools().get(0).name());
    }

    @Test
    void toolsCallReturnsSanitizedPiiOutput() {
        McpSchema.JSONRPCResponse response = post("""
                {"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"scan_customer","arguments":{"mobile":"13812341234"}}}
                """);
        McpSchema.CallToolResult callResult = assertInstanceOf(McpSchema.CallToolResult.class, response.result());
        assertFalse(Boolean.TRUE.equals(callResult.isError()));
        String text = ((McpSchema.TextContent) callResult.content().get(0)).text();
        assertTrue(text.contains("138****1234"));
        assertTrue(text.contains("139****5678"));
        assertFalse(text.contains("13812341234"));
        assertFalse(text.contains("13912345678"));
    }

    @Test
    void toolsCallForUnknownOrAssistantToolReturnsErrorResult() {
        McpSchema.JSONRPCResponse assistantOnly = post("""
                {"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"assistant_only","arguments":{}}}
                """);
        McpSchema.CallToolResult denied = assertInstanceOf(McpSchema.CallToolResult.class, assistantOnly.result());
        assertTrue(Boolean.TRUE.equals(denied.isError()));
    }

    @Test
    void rejectsUnauthorizedInvalidPayloadAndUnsupportedMethods() {
        ResponseEntity<?> unauthorized = controller.handlePost("{}", "application/json", null);
        assertEquals(HttpStatus.UNAUTHORIZED, unauthorized.getStatusCode());
        assertTrue(unauthorized.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE).contains("resource_metadata="));

        ResponseEntity<?> invalidToken = controller.handlePost("{}", "application/json", "Bearer bad");
        assertEquals(HttpStatus.UNAUTHORIZED, invalidToken.getStatusCode());

        ResponseEntity<?> invalidJson = controller.handlePost("not-json", "application/json", "Bearer valid-token");
        assertEquals(HttpStatus.BAD_REQUEST, invalidJson.getStatusCode());

        McpSchema.JSONRPCResponse unknown = post("""
                {"jsonrpc":"2.0","id":9,"method":"resources/list"}
                """);
        assertNull(unknown.result());
        assertEquals(McpSchema.ErrorCodes.METHOD_NOT_FOUND, unknown.error().code());

        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, controller.handleGet().getStatusCode());
        assertEquals(HttpStatus.NO_CONTENT, controller.handleDelete().getStatusCode());
        assertTrue(post("""
                {"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"scan_customer","arguments":{"size":100}}}
                """).result() instanceof McpSchema.CallToolResult);
    }

    @Test
    void disabledGatewayReturns503() {
        properties.setEnabled(false);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                controller.handlePost("{}", "application/json", "Bearer valid-token").getStatusCode());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, controller.handleGet().getStatusCode());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, controller.handleDelete().getStatusCode());
    }
}
