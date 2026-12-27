package com.cxl.ai.copilot.assistant.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.cxl.ai.copilot.assistant.KnowledgeTestFixtures;
import com.cxl.ai.copilot.assistant.api.AssistantModels;
import com.cxl.ai.copilot.assistant.autoconfigure.AiAssistantProperties;
import com.cxl.ai.copilot.assistant.knowledge.KnowledgeBundleLoader;
import com.cxl.ai.copilot.assistant.knowledge.KnowledgeSearchService;
import com.cxl.ai.copilot.assistant.prompt.DefaultPromptTemplateProvider;
import com.cxl.ai.copilot.assistant.prompt.SuggestionProvider;
import com.cxl.ai.copilot.assistant.store.AssistantMessageStore;
import com.cxl.ai.copilot.assistant.store.AssistantSessionStore;
import com.cxl.ai.copilot.assistant.store.InMemoryAssistantMessageStore;
import com.cxl.ai.copilot.assistant.store.InMemoryAssistantSessionStore;
import com.cxl.ai.copilot.core.llm.OpenAiCompatClient;
import com.cxl.ai.copilot.core.llm.OpenAiCompatConfig;
import com.cxl.ai.copilot.core.principal.PrincipalContext;
import com.cxl.ai.copilot.core.security.InMemoryRateLimiter;
import com.cxl.ai.copilot.core.security.PiiSanitizer;
import com.cxl.ai.copilot.core.support.DefaultIdGenerator;
import com.cxl.ai.copilot.core.tool.AiTool;
import com.cxl.ai.copilot.core.tool.AiToolChannel;
import com.cxl.ai.copilot.core.tool.AiToolContext;
import com.cxl.ai.copilot.core.tool.AiToolRegistry;
import com.cxl.ai.copilot.core.tool.AiToolRiskLevel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AssistantChatServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final PrincipalContext tenantPrincipal = new PrincipalContext(
            "t1", "u1", "TENANT", Set.of("ORDER_VIEW"), Map.of(), false, PrincipalContext.ActorType.HUMAN);

    private static class Fixture {
        final AiAssistantProperties properties = new AiAssistantProperties();
        final AssistantMessageStore messageStore = new InMemoryAssistantMessageStore();
        final AssistantSessionStore sessionStore;
        final KnowledgeSearchService searchService;
        final PiiSanitizer piiSanitizer;
        final AiToolRegistry toolRegistry;

        Fixture(Path tempDir, ObjectMapper objectMapper, OpenAiCompatClient llmClient,
                List<AiTool> tools) throws Exception {
            KnowledgeTestFixtures.writeBundle(tempDir, objectMapper);
            properties.setKnowledgeDir(tempDir.toString());
            properties.setBaseUrl("http://localhost:1");
            properties.setApiKey("k");
            sessionStore = new InMemoryAssistantSessionStore(messageStore);
            searchService = new KnowledgeSearchService(new KnowledgeBundleLoader(objectMapper, properties));
            piiSanitizer = new PiiSanitizer(objectMapper);
            toolRegistry = new AiToolRegistry(tools);
            service = new AssistantChatService(properties, sessionStore, messageStore, searchService,
                    new DefaultPromptTemplateProvider(properties), new SuggestionProvider.Default(),
                    llmClient, new InMemoryRateLimiter(), piiSanitizer, toolRegistry,
                    new DefaultIdGenerator(), objectMapper);
        }

        final AssistantChatService service;
    }

    private OpenAiCompatClient offlineClient() {
        return new OpenAiCompatClient(new OpenAiCompatConfig(), objectMapper);
    }

    private List<Map<String, Object>> collect(AssistantChatService service, PrincipalContext principal,
                                              AssistantModels.ChatRequest request) throws Exception {
        List<Map<String, Object>> events = new ArrayList<>();
        service.streamTo(principal, request, (event, data) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("event", event);
            row.put("data", data);
            events.add(row);
        });
        return events;
    }

    private Map<String, Object> event(List<Map<String, Object>> events, String name) {
        return events.stream()
                .filter(row -> name.equals(row.get("event")))
                .map(row -> (Map<String, Object>) row.get("data"))
                .findFirst()
                .orElse(null);
    }

    @Test
    void offlineFallbackStreamsEventsWithAudienceIsolatedReferences(@TempDir Path tempDir) throws Exception {
        Fixture fixture = new Fixture(tempDir, objectMapper, offlineClient(), List.of());
        List<Map<String, Object>> events = collect(fixture.service, tenantPrincipal,
                new AssistantModels.ChatRequest(null, "怎么创建订单", "/orders"));

        assertEquals("meta", events.get(0).get("event"));
        assertEquals("done", events.get(events.size() - 1).get("event"));
        Map<String, Object> done = event(events, "done");
        assertNotNull(done);
        assertEquals("OFFLINE_SEARCH", done.get("fallbackMode"));
        assertEquals("offline", done.get("mode"));
        assertNotNull(event(events, "delta"));
        List<?> references = (List<?>) event(events, "references").get("references");
        assertFalse(references.isEmpty());
        assertTrue(references.stream().allMatch(item -> "orders".equals(((AssistantModels.ReferenceView) item).docId())));

        Map<String, Object> unsupportedDone = event(
                collect(fixture.service, tenantPrincipal, new AssistantModels.ChatRequest(null, "批量导入历史订单", null)),
                "done");
        assertTrue(String.valueOf(unsupportedDone.get("content")).contains("不支持批量导入"));
    }

    @Test
    void onlineReplyFiltersUnauthorizedLinksOnDeltaAndFinal(@TempDir Path tempDir) throws Exception {
        OpenAiCompatClient fakeLlm = new OpenAiCompatClient(
                new OpenAiCompatConfig("http://localhost:1", "k", "fake", 100, 5, 5), objectMapper) {
            @Override
            public ChatResult completeStreaming(List<ObjectNode> messages, List<ToolSpec> tools, StreamListener listener) {
                String text = "请查看[秘密入口](/admin/secret)以及[订单列表](/orders)";
                listener.onDelta(text);
                return new ChatResult(text, "stop", 1, 1, List.of(), true);
            }
        };
        Fixture fixture = new Fixture(tempDir, objectMapper, fakeLlm, List.of());
        List<Map<String, Object>> events = collect(fixture.service, tenantPrincipal,
                new AssistantModels.ChatRequest(null, "怎么创建订单", "/orders"));

        String deltaText = events.stream()
                .filter(row -> "delta".equals(row.get("event")))
                .map(row -> String.valueOf(((Map<?, ?>) row.get("data")).get("delta")))
                .reduce("", String::concat);
        assertFalse(deltaText.contains("/admin/secret"));
        assertTrue(deltaText.contains("秘密入口"));
        assertTrue(deltaText.contains("[订单列表](/orders)"));
        Map<String, Object> done = event(events, "done");
        assertEquals("LLM", done.get("fallbackMode"));
        assertEquals("online", done.get("mode"));
        assertFalse(String.valueOf(done.get("content")).contains("/admin/secret"));
        assertTrue(String.valueOf(done.get("content")).contains("[订单列表](/orders)"));
    }

    @Test
    void onlineReplyKeepsNormalBusinessTextAndFiltersSplitUnauthorizedLink(@TempDir Path tempDir) throws Exception {
        OpenAiCompatClient fakeLlm = new OpenAiCompatClient(
                new OpenAiCompatConfig("http://localhost:1", "k", "fake", 100, 5, 5), objectMapper) {
            @Override
            public ChatResult completeStreaming(List<ObjectNode> messages, List<ToolSpec> tools, StreamListener listener) {
                String text = "当前订单状态可以在订单列表页面查看。请尝试 update 订单状态后再试。"
                        + "请查看[秘密入口](/ad";
                listener.onDelta("当前订单状态可以在订单列表页面查看。请尝试 update 订单状态后再试。");
                listener.onDelta("请查看[秘密入口](/ad");
                listener.onDelta("min/secret)以及[订单列表](/orders)");
                return new ChatResult(text + "min/secret)以及[订单列表](/orders)", "stop", 1, 1, List.of(), true);
            }
        };
        Fixture fixture = new Fixture(tempDir, objectMapper, fakeLlm, List.of());
        List<Map<String, Object>> events = collect(fixture.service, tenantPrincipal,
                new AssistantModels.ChatRequest(null, "怎么更新订单", "/orders"));

        String deltaText = events.stream()
                .filter(row -> "delta".equals(row.get("event")))
                .map(row -> String.valueOf(((Map<?, ?>) row.get("data")).get("delta")))
                .reduce("", String::concat);
        assertTrue(deltaText.contains("请尝试 update 订单状态后再试。"));
        assertFalse(deltaText.contains("/admin/secret"));
        assertTrue(deltaText.contains("[订单列表](/orders)"));
        Map<String, Object> done = event(events, "done");
        String content = String.valueOf(done.get("content"));
        assertTrue(content.contains("请尝试 update 订单状态后再试。"));
        assertFalse(content.contains("/admin/secret"));
    }

    @Test
    void mergesAssistantChannelToolsAndSanitizesToolOutput(@TempDir Path tempDir) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        OpenAiCompatClient fakeLlm = new OpenAiCompatClient(
                new OpenAiCompatConfig("http://localhost:1", "k", "fake", 100, 5, 5), objectMapper) {
            @Override
            public ChatResult completeStreaming(List<ObjectNode> messages, List<ToolSpec> tools, StreamListener listener) {
                if (calls.getAndIncrement() == 0) {
                    return new ChatResult("", "", 1, 1,
                            List.of(new ToolCall("call_1", "lookup_customer", "{}")), true);
                }
                String toolContent = null;
                for (ObjectNode message : messages) {
                    if ("tool".equals(message.path("role").asText())) {
                        toolContent = message.path("content").asText();
                    }
                }
                assertNotNull(toolContent);
                assertFalse(toolContent.contains("13812341234"));
                assertFalse(toolContent.contains("13912345678"));
                assertTrue(toolContent.contains("138****1234"));
                return new ChatResult("已完成查询", "stop", 2, 2, List.of(), true);
            }
        };
        AiTool customerTool = new AiTool() {
            @Override
            public String name() { return "lookup_customer"; }
            @Override
            public String title() { return "查询客户"; }
            @Override
            public String description() { return "查询客户摘要"; }
            @Override
            public AiToolRiskLevel riskLevel() { return AiToolRiskLevel.L0_DOC; }
            @Override
            public Set<AiToolChannel> channels() { return Set.of(AiToolChannel.ASSISTANT); }
            @Override
            public String inputSchemaJson() { return "{\"type\":\"object\"}"; }
            @Override
            public Object execute(AiToolContext context, Map<String, Object> arguments) {
                return Map.of("customerMobile", "13812341234", "summary", "联系 13912345678");
            }
        };
        AiTool writeTool = new AiTool() {
            @Override
            public String name() { return "write_order"; }
            @Override
            public String title() { return "写订单"; }
            @Override
            public String description() { return "写操作"; }
            @Override
            public AiToolRiskLevel riskLevel() { return AiToolRiskLevel.L2_WRITE; }
            @Override
            public Set<AiToolChannel> channels() { return Set.of(AiToolChannel.ASSISTANT); }
            @Override
            public String inputSchemaJson() { return "{\"type\":\"object\"}"; }
            @Override
            public Object execute(AiToolContext context, Map<String, Object> arguments) {
                return Map.of("ok", true);
            }
        };
        Fixture fixture = new Fixture(tempDir, objectMapper, fakeLlm, List.of(customerTool, writeTool));
        assertEquals(List.of("search_help_docs", "get_help_section", "lookup_permitted_routes", "lookup_customer"),
                fixture.service.toolSpecsFor(tenantPrincipal).stream().map(OpenAiCompatClient.ToolSpec::name).toList());

        List<Map<String, Object>> events = collect(fixture.service, tenantPrincipal,
                new AssistantModels.ChatRequest(null, "查询客户", "/orders"));
        assertEquals("已完成查询", event(events, "done").get("content"));
        assertEquals(2, calls.get());
    }

    @Test
    void llmFailureFallsBackToOfflineSearch(@TempDir Path tempDir) throws Exception {
        OpenAiCompatClient failingLlm = new OpenAiCompatClient(
                new OpenAiCompatConfig("http://localhost:1", "k", "fake", 100, 5, 5), objectMapper) {
            @Override
            public ChatResult completeStreaming(List<ObjectNode> messages, List<ToolSpec> tools, StreamListener listener) {
                throw new LlmException("boom");
            }
        };
        Fixture fixture = new Fixture(tempDir, objectMapper, failingLlm, List.of());
        List<Map<String, Object>> events = collect(fixture.service, tenantPrincipal,
                new AssistantModels.ChatRequest(null, "怎么创建订单", "/orders"));
        Map<String, Object> done = event(events, "done");
        assertEquals("LLM_ERROR", done.get("fallbackMode"));
        assertTrue(String.valueOf(done.get("content")).contains("离线检索"));
    }

    @Test
    void sessionLifecycleFeedbackRateLimitAndSuggestions(@TempDir Path tempDir) throws Exception {
        Fixture fixture = new Fixture(tempDir, objectMapper, offlineClient(), List.of());
        AssistantModels.SessionSummary created = fixture.service.createSession(tenantPrincipal,
                new AssistantModels.CreateSessionRequest("订单会话", "/orders"));
        assertEquals(1, fixture.service.listSessions(tenantPrincipal).size());
        assertEquals(created.id(), fixture.service.getSession(tenantPrincipal, created.id()).session().id());

        List<Map<String, Object>> events = collect(fixture.service, tenantPrincipal,
                new AssistantModels.ChatRequest(created.id(), "怎么创建订单", "/orders"));
        String messageId = String.valueOf(event(events, "done").get("messageId"));
        AssistantModels.FeedbackResponse feedback = fixture.service.submitFeedback(tenantPrincipal, messageId,
                new AssistantModels.FeedbackRequest("UP", "步骤清楚"));
        assertEquals("UP", feedback.feedback());
        assertEquals("步骤清楚", fixture.service.getSession(tenantPrincipal, created.id())
                .messages().stream().filter(message -> "ASSISTANT".equals(message.role()))
                .findFirst().orElseThrow().feedbackReason());

        fixture.service.deleteSession(tenantPrincipal, created.id());
        assertEquals(0, fixture.service.listSessions(tenantPrincipal).size());

        List<AssistantModels.SuggestedQuestion> suggested = fixture.service
                .suggestions(tenantPrincipal, "/orders").questions();
        assertEquals("如何创建订单？", suggested.get(0).question());
        assertTrue(suggested.stream().noneMatch(question -> question.question().contains("入库")));

        fixture.properties.getRateLimit().setPerMinute(1);
        fixture.properties.getRateLimit().setPerDay(100);
        assertTrue(fixture.service.checkRateLimit(tenantPrincipal).allowed());
        assertFalse(fixture.service.checkRateLimit(tenantPrincipal).allowed());
        assertNotEquals(0, fixture.service.cleanupExpiredSessions(java.time.LocalDateTime.now().plusDays(365)));
        assertNotNull(fixture.piiSanitizer.sanitizeText("13812341234"));
    }
}
