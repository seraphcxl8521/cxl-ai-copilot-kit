package com.cxl.ai.copilot.core.tool;

import com.cxl.ai.copilot.core.error.AiException;
import com.cxl.ai.copilot.core.principal.PrincipalContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiToolRegistryTest {

    private static AiTool tool(String name, AiToolRiskLevel risk, Set<AiToolChannel> channels,
                               List<String> authorities) {
        return new AiTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String title() {
                return name;
            }

            @Override
            public String description() {
                return name;
            }

            @Override
            public AiToolRiskLevel riskLevel() {
                return risk;
            }

            @Override
            public Set<AiToolChannel> channels() {
                return channels;
            }

            @Override
            public String inputSchemaJson() {
                return "{\"type\":\"object\"}";
            }

            @Override
            public List<String> requiredAuthorities() {
                return authorities;
            }

            @Override
            public Object execute(AiToolContext context, Map<String, Object> arguments) {
                return Map.of("ok", true);
            }
        };
    }

    @Test
    void filtersByChannelAndPrincipalAuthorities() {
        AiToolRegistry registry = new AiToolRegistry(List.of(
                tool("docs", AiToolRiskLevel.L0_DOC, Set.of(AiToolChannel.ASSISTANT, AiToolChannel.MCP), List.of()),
                tool("admin_mcp", AiToolRiskLevel.L1_READ, Set.of(AiToolChannel.MCP), List.of("ADMIN")),
                tool("assistant_only", AiToolRiskLevel.L0_DOC, Set.of(AiToolChannel.ASSISTANT), List.of())));
        PrincipalContext user = new PrincipalContext("t1", "u1", "TENANT", Set.of(), Map.of(), false, PrincipalContext.ActorType.HUMAN);
        PrincipalContext admin = new PrincipalContext("t1", "u2", "TENANT", Set.of("ADMIN"), Map.of(), false, PrincipalContext.ActorType.HUMAN);

        assertEquals(List.of("docs", "assistant_only"),
                registry.visibleTools(user, AiToolChannel.ASSISTANT).stream().map(AiTool::name).toList());
        assertEquals(List.of("docs"),
                registry.visibleTools(user, AiToolChannel.MCP).stream().map(AiTool::name).toList());
        assertEquals(List.of("docs", "admin_mcp"),
                registry.visibleTools(admin, AiToolChannel.MCP).stream().map(AiTool::name).toList());

        Optional<AiTool> hidden = registry.findVisible("admin_mcp", user, AiToolChannel.MCP);
        assertTrue(hidden.isEmpty());
        assertTrue(registry.findVisible("assistant_only", user, AiToolChannel.MCP).isEmpty());
        assertEquals("docs", registry.findVisible("docs", user, AiToolChannel.MCP).orElseThrow().name());
    }

    @Test
    void paginationGuardDefaultsClampsAndRejectsOversizedPages() {
        assertEquals(new PaginationGuard.Page(1, 20), PaginationGuard.resolve(Map.of()));
        assertEquals(40, PaginationGuard.resolve(Map.of("page", "3", "size", "20")).offset());
        assertThrows(AiException.class, () -> PaginationGuard.resolve(Map.of("size", 51)));
        assertThrows(AiException.class, () -> PaginationGuard.resolve(Map.of("page", 0)));
        assertThrows(AiException.class, () -> PaginationGuard.resolve(Map.of("size", "abc")));
        assertEquals(new PaginationGuard.Page(2, 50), PaginationGuard.clamp(Map.of("page", 2, "size", 200)));
    }
}
