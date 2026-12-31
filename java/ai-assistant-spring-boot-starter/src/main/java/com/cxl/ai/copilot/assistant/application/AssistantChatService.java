package com.cxl.ai.copilot.assistant.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.cxl.ai.copilot.assistant.api.AssistantModels;
import com.cxl.ai.copilot.assistant.autoconfigure.AiAssistantProperties;
import com.cxl.ai.copilot.assistant.knowledge.KnowledgeModels;
import com.cxl.ai.copilot.assistant.knowledge.KnowledgeSearchService;
import com.cxl.ai.copilot.assistant.prompt.PromptTemplateProvider;
import com.cxl.ai.copilot.assistant.prompt.SuggestionProvider;
import com.cxl.ai.copilot.assistant.store.AssistantMessage;
import com.cxl.ai.copilot.assistant.store.AssistantMessageStore;
import com.cxl.ai.copilot.assistant.store.AssistantSession;
import com.cxl.ai.copilot.assistant.store.AssistantSessionStore;
import com.cxl.ai.copilot.core.error.AiException;
import com.cxl.ai.copilot.core.llm.OpenAiCompatClient;
import com.cxl.ai.copilot.core.principal.PrincipalContext;
import com.cxl.ai.copilot.core.security.AiRateLimiter;
import com.cxl.ai.copilot.core.security.PiiSanitizer;
import com.cxl.ai.copilot.core.support.IdGenerator;
import com.cxl.ai.copilot.core.tool.AiTool;
import com.cxl.ai.copilot.core.tool.AiToolChannel;
import com.cxl.ai.copilot.core.tool.AiToolContext;
import com.cxl.ai.copilot.core.tool.AiToolRegistry;
import com.cxl.ai.copilot.core.tool.AiToolRiskLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class AssistantChatService implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(AssistantChatService.class);
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_QUESTION_LENGTH = 1000;
    private static final int HISTORY_ROUNDS = 6;
    private static final int MAX_TOOL_ROUNDS = 3;
    private static final Set<String> BUILTIN_TOOL_NAMES = Set.of(
            "search_help_docs", "get_help_section", "lookup_permitted_routes");

    private final AiAssistantProperties properties;
    private final AssistantSessionStore sessionStore;
    private final AssistantMessageStore messageStore;
    private final KnowledgeSearchService searchService;
    private final PromptTemplateProvider promptProvider;
    private final SuggestionProvider suggestionProvider;
    private final OpenAiCompatClient llmClient;
    private final AiRateLimiter rateLimiter;
    private final PiiSanitizer piiSanitizer;
    private final AiToolRegistry toolRegistry;
    private final IdGenerator idGenerator;
    private final ObjectMapper objectMapper;
    private final ExecutorService executor;

    public AssistantChatService(AiAssistantProperties properties,
                                AssistantSessionStore sessionStore,
                                AssistantMessageStore messageStore,
                                KnowledgeSearchService searchService,
                                PromptTemplateProvider promptProvider,
                                SuggestionProvider suggestionProvider,
                                OpenAiCompatClient llmClient,
                                AiRateLimiter rateLimiter,
                                PiiSanitizer piiSanitizer,
                                AiToolRegistry toolRegistry,
                                IdGenerator idGenerator,
                                ObjectMapper objectMapper) {
        this(properties, sessionStore, messageStore, searchService, promptProvider, suggestionProvider,
                llmClient, rateLimiter, piiSanitizer, toolRegistry, idGenerator, objectMapper,
                Executors.newVirtualThreadPerTaskExecutor());
    }

    public AssistantChatService(AiAssistantProperties properties,
                                AssistantSessionStore sessionStore,
                                AssistantMessageStore messageStore,
                                KnowledgeSearchService searchService,
                                PromptTemplateProvider promptProvider,
                                SuggestionProvider suggestionProvider,
                                OpenAiCompatClient llmClient,
                                AiRateLimiter rateLimiter,
                                PiiSanitizer piiSanitizer,
                                AiToolRegistry toolRegistry,
                                IdGenerator idGenerator,
                                ObjectMapper objectMapper,
                                ExecutorService executor) {
        this.executor = executor;
        this.properties = properties;
        this.sessionStore = sessionStore;
        this.messageStore = messageStore;
        this.searchService = searchService;
        this.promptProvider = promptProvider;
        this.suggestionProvider = suggestionProvider;
        this.llmClient = llmClient;
        this.rateLimiter = rateLimiter;
        this.piiSanitizer = piiSanitizer;
        this.toolRegistry = toolRegistry;
        this.idGenerator = idGenerator;
        this.objectMapper = objectMapper;
    }

    @FunctionalInterface
    public interface EventConsumer {
        void accept(String event, Object data) throws IOException;
    }

    @FunctionalInterface
    private interface DeltaConsumer {
        void accept(String delta) throws IOException;
    }

    public AssistantModels.SuggestionsResponse suggestions(PrincipalContext principal, String currentPath) {
        List<AssistantModels.SuggestedQuestion> questions = new ArrayList<>();
        List<String> raw = suggestionProvider.suggestedQuestions(
                principal, currentPath, searchService.permittedRoutes(principal));
        for (int i = 0; i < raw.size(); i += 1) {
            questions.add(new AssistantModels.SuggestedQuestion("q" + (i + 1), raw.get(i)));
        }
        return new AssistantModels.SuggestionsResponse(
                questions,
                properties.isOnline() ? "online" : "offline",
                currentPath == null ? "" : currentPath.trim()
        );
    }

    public List<AssistantModels.SessionSummary> listSessions(PrincipalContext principal) {
        return sessionStore.listActive(principal.tenantId(), principal.userId(), principal.audience())
                .stream().map(this::toSummary).toList();
    }

    public AssistantModels.SessionDetail getSession(PrincipalContext principal, String sessionId) {
        AssistantSession session = requireOwnedSession(principal, sessionId);
        List<AssistantMessage> messages = messageStore.listBySession(
                principal.tenantId(), principal.userId(), session.id());
        return new AssistantModels.SessionDetail(
                toSummary(session),
                messages.stream().map(this::toMessageView).toList()
        );
    }

    public AssistantModels.SessionSummary createSession(PrincipalContext principal,
                                                        AssistantModels.CreateSessionRequest request) {
        LocalDateTime now = LocalDateTime.now();
        String title = request == null || request.title() == null || request.title().isBlank()
                ? "新会话" : truncate(request.title().trim(), 128);
        String lastPagePath = request == null || request.lastPagePath() == null || request.lastPagePath().isBlank()
                ? null : truncate(request.lastPagePath().trim(), 256);
        AssistantSession session = new AssistantSession(
                idGenerator.nextId(),
                principal.tenantId(),
                principal.userId(),
                principal.audience(),
                title,
                lastPagePath,
                0,
                false,
                null,
                now,
                now
        );
        sessionStore.save(session);
        return toSummary(session);
    }

    public void deleteSession(PrincipalContext principal, String sessionId) {
        AssistantSession session = requireOwnedSession(principal, sessionId);
        sessionStore.update(session.markDeleted(LocalDateTime.now()));
    }

    public AssistantModels.FeedbackResponse submitFeedback(PrincipalContext principal, String messageId,
                                                           AssistantModels.FeedbackRequest request) {
        String feedback = request == null || request.feedback() == null
                ? "" : request.feedback().trim().toUpperCase(Locale.ROOT);
        if (!List.of("UP", "DOWN").contains(feedback)) {
            throw AiException.badRequest("feedback must be UP or DOWN");
        }
        String reason = request.reason() == null || request.reason().isBlank()
                ? null : truncate(request.reason().trim(), 256);
        AssistantMessage message = requireOwnedMessage(principal, messageId);
        if (!"ASSISTANT".equals(message.role())) {
            throw AiException.badRequest("Only assistant messages can receive feedback");
        }
        messageStore.updateFeedback(principal.tenantId(), message.id(), feedback, reason);
        return new AssistantModels.FeedbackResponse(String.valueOf(message.id()), feedback, reason);
    }

    public AiRateLimiter.Decision checkRateLimit(PrincipalContext principal) {
        String userKey = principal.tenantId() + ":" + principal.userId();
        AiRateLimiter.Decision minute = rateLimiter.tryAcquire(
                "assistant:" + userKey + ":minute", properties.getRateLimit().getPerMinute(), 60);
        if (!minute.allowed()) {
            return minute;
        }
        AiRateLimiter.Decision day = rateLimiter.tryAcquire(
                "assistant:" + userKey + ":day", properties.getRateLimit().getPerDay(), 86400);
        if (!day.allowed()) {
            return day;
        }
        return AiRateLimiter.Decision.allow(minute.remaining());
    }

    public void streamTo(PrincipalContext principal, AssistantModels.ChatRequest request, EventConsumer sink)
            throws IOException {
        if (principal == null) {
            throw AiException.unauthorized("Unauthenticated principal");
        }
        if (request == null || request.question() == null || request.question().trim().isEmpty()) {
            throw AiException.badRequest("question must not be empty");
        }
        String question = request.question().trim();
        if (question.length() > MAX_QUESTION_LENGTH) {
            throw AiException.badRequest("question must not exceed 1000 characters");
        }
        String currentPath = request.currentPath() == null || request.currentPath().isBlank()
                ? null : truncate(request.currentPath().trim(), 256);

        AssistantSession session = resolveOrCreateSession(principal, request, question, currentPath);
        LocalDateTime now = LocalDateTime.now();
        AssistantMessage userMessage = new AssistantMessage(
                idGenerator.nextId(),
                principal.tenantId(),
                session.id(),
                principal.userId(),
                "USER",
                question,
                currentPath,
                "[]",
                "[]",
                null,
                0,
                0,
                0,
                "LLM",
                null,
                null,
                null,
                now,
                now
        );
        messageStore.save(userMessage);

        List<AssistantMessage> history = loadHistory(principal, session.id(), userMessage.id());
        String title = session.title();
        if (title == null || title.isBlank() || "新会话".equals(title)) {
            title = truncate(question, 32);
        }
        session = session.withState(title, currentPath, session.messageCount() + 1, now);
        sessionStore.update(session);

        long sessionId = session.id();
        long userMessageId = userMessage.id();
        long startedAt = System.nanoTime();
        sink.accept("meta", Map.of(
                "sessionId", String.valueOf(sessionId),
                "userMessageId", String.valueOf(userMessageId),
                "mode", properties.isOnline() ? "online" : "offline"
        ));

        AssistantReply reply = generateReply(principal, question, currentPath, history,
                delta -> sink.accept("delta", Map.of("delta", delta)));
        sink.accept("references", Map.of("references", reply.references()));
        sink.accept("routes", Map.of("routes", reply.routes()));
        int latencyMs = (int) ((System.nanoTime() - startedAt) / 1_000_000L);
        LocalDateTime finishedAt = LocalDateTime.now();
        AssistantMessage assistantMessage = new AssistantMessage(
                idGenerator.nextId(),
                principal.tenantId(),
                sessionId,
                principal.userId(),
                "ASSISTANT",
                reply.content(),
                currentPath,
                writeJson(reply.references()),
                writeJson(reply.routes()),
                reply.model(),
                reply.promptTokens(),
                reply.completionTokens(),
                latencyMs,
                reply.fallbackMode(),
                null,
                null,
                null,
                finishedAt,
                finishedAt
        );
        messageStore.save(assistantMessage);
        sessionStore.update(session.withState(session.title(), session.lastPagePath(),
                session.messageCount() + 1, finishedAt));
        sink.accept("done", Map.of(
                "messageId", String.valueOf(assistantMessage.id()),
                "sessionId", String.valueOf(sessionId),
                "fallbackMode", reply.fallbackMode(),
                "model", reply.model() == null ? "" : reply.model(),
                "latencyMs", latencyMs,
                "mode", "LLM".equals(reply.fallbackMode()) ? "online" : "offline",
                "content", reply.content()
        ));
    }

    public SseEmitter streamChat(PrincipalContext principal, AssistantModels.ChatRequest request) {
        long timeoutMs = Math.max(65_000L,
                ((long) Math.max(1, properties.getTimeoutSeconds()) * (MAX_TOOL_ROUNDS + 1) + 10L) * 1000L);
        SseEmitter emitter = new SseEmitter(timeoutMs);
        executor.submit(() -> {
            try {
                streamTo(principal, request, (name, data) ->
                        emitter.send(SseEmitter.event().name(name).data(objectMapper.writeValueAsString(data))));
                emitter.complete();
            } catch (Exception ex) {
                log.warn("Assistant stream failed: {}", ex.getMessage());
                try {
                    emitter.send(SseEmitter.event().name("error").data(objectMapper.writeValueAsString(Map.of(
                            "message", promptProvider.streamErrorMessage(),
                            "fallbackMode", "OFFLINE_SEARCH"
                    ))));
                } catch (Exception ignored) {
                    // emitter may already be closed by the client
                }
                emitter.complete();
            }
        });
        return emitter;
    }

    public int cleanupExpiredSessions(LocalDateTime now) {
        int retentionDays = Math.max(1, properties.getRetentionDays());
        return sessionStore.purgeExpired(now.minusDays(retentionDays));
    }

    public List<OpenAiCompatClient.ToolSpec> toolSpecsFor(PrincipalContext principal) {
        List<OpenAiCompatClient.ToolSpec> specs = new ArrayList<>(builtInToolSpecs());
        if (toolRegistry != null) {
            for (AiTool tool : toolRegistry.visibleTools(principal, AiToolChannel.ASSISTANT)) {
                if (BUILTIN_TOOL_NAMES.contains(tool.name()) || !assistantToolAllowed(tool)) {
                    continue;
                }
                specs.add(new OpenAiCompatClient.ToolSpec(
                        tool.name(),
                        tool.description() == null || tool.description().isBlank()
                                ? tool.title() : tool.description(),
                        parseSchema(tool.inputSchemaJson())
                ));
            }
        }
        return specs;
    }

    private AssistantSession resolveOrCreateSession(PrincipalContext principal, AssistantModels.ChatRequest request,
                                                    String question, String currentPath) {
        String requestedSessionId = request.sessionId() == null ? "" : request.sessionId().trim();
        if (requestedSessionId.isEmpty() || "new".equalsIgnoreCase(requestedSessionId)) {
            LocalDateTime now = LocalDateTime.now();
            AssistantSession session = new AssistantSession(
                    idGenerator.nextId(),
                    principal.tenantId(),
                    principal.userId(),
                    principal.audience(),
                    truncate(question, 32),
                    currentPath,
                    0,
                    false,
                    null,
                    now,
                    now
            );
            sessionStore.save(session);
            return session;
        }
        return requireOwnedSession(principal, requestedSessionId);
    }

    private AssistantReply generateReply(PrincipalContext principal, String question, String currentPath,
                                         List<AssistantMessage> history, DeltaConsumer deltaConsumer)
            throws IOException {
        OfflineReply offline = buildOfflineReply(principal, question, currentPath);
        if (!llmClient.isConfigured()) {
            if (!offline.content().isEmpty()) {
                deltaConsumer.accept(offline.content());
            }
            return new AssistantReply(offline.content(), offline.references(), offline.routes(),
                    null, 0, 0, "OFFLINE_SEARCH");
        }
        try {
            return callLlmWithTools(principal, question, currentPath, history, offline, deltaConsumer);
        } catch (RuntimeException | IOException ex) {
            log.warn("LLM failed, falling back to offline search: {}", ex.getMessage());
            String content = offline.content();
            if (!offline.hasStrongHit()) {
                content = promptProvider.llmErrorPrefix(false) + (content.isEmpty()
                        ? promptProvider.emptyReplyFallback() : content);
            } else {
                content = promptProvider.llmErrorPrefix(true) + content;
            }
            if (!content.isEmpty()) {
                deltaConsumer.accept(content);
            }
            return new AssistantReply(content, offline.references(), offline.routes(),
                    properties.toOpenAiConfig().effectiveModel(), 0, 0, "LLM_ERROR");
        }
    }

    private AssistantReply callLlmWithTools(PrincipalContext principal, String question, String currentPath,
                                            List<AssistantMessage> history, OfflineReply offline,
                                            DeltaConsumer deltaConsumer) throws IOException {
        List<KnowledgeModels.Chunk> referenceChunks = new ArrayList<>();
        for (AssistantModels.ReferenceView ref : offline.references()) {
            KnowledgeModels.Chunk chunk = searchService.findSection(ref.docId(), ref.sectionId());
            if (chunk != null) {
                referenceChunks.add(chunk);
            }
        }
        PromptTemplateProvider.PromptContext promptContext = new PromptTemplateProvider.PromptContext(
                properties.getAppName(),
                currentPath,
                principal,
                offline.unsupported() == null ? null : offline.unsupported().text(),
                offline.guard() == null ? null : offline.guard().chunk().content(),
                offline.allPermittedRoutes(),
                referenceChunks
        );
        List<ObjectNode> messages = new ArrayList<>();
        messages.add(chatMessage("system", promptProvider.buildSystemPrompt(promptContext)));
        for (AssistantMessage item : history) {
            if ("USER".equals(item.role()) || "ASSISTANT".equals(item.role())) {
                messages.add(chatMessage("USER".equals(item.role()) ? "user" : "assistant", item.content()));
            }
        }
        messages.add(chatMessage("user", question));

        List<OpenAiCompatClient.ToolSpec> tools = toolSpecsFor(principal);
        StringBuilder emitted = new StringBuilder();
        StringBuilder pendingLink = new StringBuilder();
        int promptTokens = 0;
        int completionTokens = 0;
        for (int round = 0; round < MAX_TOOL_ROUNDS; round += 1) {
            OpenAiCompatClient.ChatResult result = llmClient.completeStreaming(
                    messages, tools,
                    delta -> {
                        emitted.append(delta);
                        pendingLink.append(delta);
                        String safe = sanitizeLlmOutput(drainSafeLinkPrefix(pendingLink), false);
                        if (safe.isEmpty()) {
                            return;
                        }
                        try {
                            deltaConsumer.accept(sanitizeRouteLinks(safe, offline.allPermittedRoutes()));
                        } catch (IOException ex) {
                            throw new OpenAiCompatClient.LlmException("SSE send failed", ex);
                        }
                    });
            promptTokens += result.promptTokens();
            completionTokens += result.completionTokens();
            if (result.toolCalls() == null || result.toolCalls().isEmpty()) {
                flushPendingLinks(pendingLink, offline.allPermittedRoutes(), deltaConsumer);
                String content = !result.content().isEmpty() ? result.content() : emitted.toString();
                if (content.isBlank()) {
                    throw new OpenAiCompatClient.LlmException("Empty LLM response");
                }
                String sanitized = sanitizeRouteLinks(sanitizeLlmOutput(content), offline.allPermittedRoutes());
                sanitized = linkPageNames(sanitized, offline.allPermittedRoutes());
                List<AssistantModels.RouteView> linkedRoutes = mergeRouteViews(
                        offline.routes(), mentionedRoutes(sanitized, offline.allPermittedRoutes()));
                return new AssistantReply(
                        sanitized,
                        offline.references(),
                        linkedRoutes,
                        properties.toOpenAiConfig().effectiveModel(),
                        promptTokens,
                        completionTokens,
                        "LLM"
                );
            }
            if (!result.content().isBlank()) {
                emitted.append(result.content());
            }
            ObjectNode assistantWithTools = chatMessage("assistant", result.content());
            ArrayNode toolCallsNode = assistantWithTools.putArray("tool_calls");
            List<ObjectNode> toolMessages = new ArrayList<>();
            for (OpenAiCompatClient.ToolCall call : result.toolCalls()) {
                ObjectNode toolCallNode = toolCallsNode.addObject();
                toolCallNode.put("id", call.id());
                toolCallNode.put("type", "function");
                ObjectNode function = toolCallNode.putObject("function");
                function.put("name", call.name());
                function.put("arguments", normalizeJson(call.argumentsJson()));
                toolMessages.add(toolMessage(call.id(), executeTool(principal, call)));
            }
            messages.add(assistantWithTools);
            messages.addAll(toolMessages);
        }
        throw new OpenAiCompatClient.LlmException("LLM tool calling exceeded max rounds");
    }

    private String drainSafeLinkPrefix(StringBuilder pending) {
        String text = pending.toString();
        int lastOpen = text.lastIndexOf('[');
        if (lastOpen < 0) {
            pending.setLength(0);
            return text;
        }
        String suffix = text.substring(lastOpen);
        boolean mayBecomeLink = suffix.matches("\\[[^\\]\\n]*")
                || suffix.matches("\\[[^\\]\\n]*\\]")
                || suffix.matches("\\[[^\\]\\n]*\\]\\([^)\\n]*");
        if (!mayBecomeLink) {
            pending.setLength(0);
            return text;
        }
        String safe = text.substring(0, lastOpen);
        pending.delete(0, lastOpen);
        return safe;
    }

    private void flushPendingLinks(StringBuilder pending, List<KnowledgeModels.Route> permitted,
                                   DeltaConsumer deltaConsumer) throws IOException {
        if (pending.isEmpty()) {
            return;
        }
        String remainder = sanitizeRouteLinks(pending.toString(), permitted);
        pending.setLength(0);
        if (!remainder.isEmpty()) {
            deltaConsumer.accept(remainder);
        }
    }

    private String executeTool(PrincipalContext principal, OpenAiCompatClient.ToolCall call) {
        try {
            JsonNode args = objectMapper.readTree(
                    call.argumentsJson() == null || call.argumentsJson().isBlank()
                            ? "{}" : call.argumentsJson());
            String name = call.name();
            if ("search_help_docs".equals(name)) {
                String query = args.path("query").asText("");
                String module = args.path("module").asText("");
                List<KnowledgeModels.SearchHit> hits = searchService.searchTop(principal, query, module, 5);
                List<Map<String, Object>> payload = new ArrayList<>();
                for (KnowledgeModels.SearchHit hit : hits) {
                    KnowledgeModels.Chunk chunk = hit.chunk();
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("docId", chunk.docId());
                    row.put("docTitle", chunk.docTitle());
                    row.put("sectionId", chunk.sectionId());
                    row.put("sectionTitle", chunk.sectionTitle());
                    row.put("module", chunk.module());
                    row.put("content", truncate(chunk.content(), 900));
                    payload.add(row);
                }
                return objectMapper.writeValueAsString(piiSanitizer.sanitize(payload));
            }
            if ("get_help_section".equals(name)) {
                String docId = args.path("docId").asText("");
                String sectionId = args.path("sectionId").asText("");
                KnowledgeModels.Chunk chunk = searchService.findSection(principal, docId, sectionId);
                if (chunk == null) {
                    return "{\"found\":false}";
                }
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("found", true);
                payload.put("docId", chunk.docId());
                payload.put("docTitle", chunk.docTitle());
                payload.put("sectionId", chunk.sectionId());
                payload.put("sectionTitle", chunk.sectionTitle());
                payload.put("content", truncate(chunk.content(), 1200));
                return objectMapper.writeValueAsString(piiSanitizer.sanitize(payload));
            }
            if ("lookup_permitted_routes".equals(name)) {
                String keyword = args.path("keyword").asText("");
                List<KnowledgeModels.Route> routes = searchService.lookupPermittedRoutes(principal, keyword, 5);
                List<Map<String, String>> payload = new ArrayList<>();
                for (KnowledgeModels.Route route : routes) {
                    payload.add(Map.of("path", route.path(), "title", route.title(), "module", route.module()));
                }
                return objectMapper.writeValueAsString(piiSanitizer.sanitize(payload));
            }
            if (toolRegistry != null) {
                AiTool tool = toolRegistry.findVisible(name, principal, AiToolChannel.ASSISTANT).orElse(null);
                if (tool != null && assistantToolAllowed(tool)) {
                    Object result = tool.execute(new AiToolContext(principal, AiToolChannel.ASSISTANT, null, null),
                            objectMapper.convertValue(args, new TypeReference<Map<String, Object>>() { }));
                    return objectMapper.writeValueAsString(piiSanitizer.sanitize(result));
                }
            }
            return objectMapper.writeValueAsString(Map.of("error", "unknown tool"));
        } catch (Exception ex) {
            return "{\"error\":\"tool failed\"}";
        }
    }

    private boolean assistantToolAllowed(AiTool tool) {
        AiToolRiskLevel risk = tool.riskLevel();
        if (risk == AiToolRiskLevel.L0_DOC) {
            return true;
        }
        if (risk == AiToolRiskLevel.L1_READ) {
            return properties.getAssistantTools() != null
                    && properties.getAssistantTools().contains(tool.name());
        }
        return false;
    }

    private List<OpenAiCompatClient.ToolSpec> builtInToolSpecs() {
        return List.of(
                new OpenAiCompatClient.ToolSpec(
                        "search_help_docs",
                        "在只读帮助知识包中检索脱敏后的帮助章节片段",
                        Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "query", Map.of("type", "string", "description", "用户问题关键词"),
                                        "module", Map.of("type", "string", "description", "可选模块名")
                                ),
                                "required", List.of("query")
                        )
                ),
                new OpenAiCompatClient.ToolSpec(
                        "get_help_section",
                        "按文档编号与章节编号读取完整帮助章节",
                        Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "docId", Map.of("type", "string"),
                                        "sectionId", Map.of("type", "string")
                                ),
                                "required", List.of("docId", "sectionId")
                        )
                ),
                new OpenAiCompatClient.ToolSpec(
                        "lookup_permitted_routes",
                        "在当前用户有权限的站内路由中按关键词查找可跳转入口",
                        Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "keyword", Map.of("type", "string", "description", "页面名称或业务关键词")
                                ),
                                "required", List.of("keyword")
                        )
                )
        );
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseSchema(String schemaJson) {
        if (schemaJson == null || schemaJson.isBlank()) {
            return Map.of("type", "object");
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(schemaJson, new TypeReference<>() { });
            return parsed == null ? Map.of("type", "object") : parsed;
        } catch (Exception ex) {
            return Map.of("type", "object");
        }
    }

    private OfflineReply buildOfflineReply(PrincipalContext principal, String question, String currentPath) {
        List<KnowledgeModels.Route> allPermitted = searchService.permittedRoutes(principal);
        KnowledgeModels.UnsupportedItem unsupported = searchService.matchUnsupported(question);
        if (unsupported != null) {
            String content = promptProvider.unsupportedPrefix() + unsupported.text()
                    + promptProvider.unsupportedSuffix();
            return new OfflineReply(content, List.of(), List.of(), unsupported, null, allPermitted, true);
        }
        KnowledgeModels.SearchHit guard = searchService.bestGuardMatch(question);
        String module = searchService.moduleFromPath(principal, currentPath);
        List<KnowledgeModels.SearchHit> hits = searchService.search(
                principal, question, null, 3, module == null ? List.of() : List.of(module)).hits();
        if (hits.isEmpty()) {
            String content = promptProvider.notCoveredMessage();
            List<KnowledgeModels.Route> routes = relevantRoutes(allPermitted, question, module, 0);
            return new OfflineReply(content, List.of(), toRouteViews(routes), null, guard, allPermitted, false);
        }
        LinkedHashSet<AssistantModels.ReferenceView> references = new LinkedHashSet<>();
        StringBuilder content = new StringBuilder();
        if (guard != null) {
            content.append(promptProvider.guardPrefix()).append(guard.chunk().content()).append("\n\n");
        } else {
            content.append(promptProvider.handbooksPrefix());
        }
        StringBuilder body = new StringBuilder();
        int index = 1;
        for (KnowledgeModels.SearchHit hit : hits) {
            KnowledgeModels.Chunk chunk = hit.chunk();
            references.add(new AssistantModels.ReferenceView(
                    chunk.docId(),
                    chunk.docTitle(),
                    chunk.sectionId(),
                    chunk.sectionTitle(),
                    chunk.source()
            ));
            content.append(index++).append(". ").append(chunk.docTitle())
                    .append(" · ").append(chunk.sectionTitle()).append("\n");
            body.append(excerpt(chunk.content(), 600)).append("\n\n");
        }
        int matchedModule = hits.get(0).chunk().module() != null ? 1 : 0;
        List<KnowledgeModels.Route> routes = relevantRoutes(
                allPermitted,
                question + " " + hits.get(0).chunk().sectionTitle() + " " + hits.get(0).chunk().module(),
                module, matchedModule);
        List<KnowledgeModels.Route> mentioned = mentionedRoutes(body.toString(), allPermitted);
        List<KnowledgeModels.Route> linkedRoutes = mergeRoutes(routes, mentioned);
        String linkedBody = linkPageNames(body.toString(), linkedRoutes);
        String linkedContent = content + linkedBody + promptProvider.offlineSuffix();
        return new OfflineReply(linkedContent, List.copyOf(references), toRouteViews(linkedRoutes),
                null, guard, allPermitted, true);
    }

    private List<KnowledgeModels.Route> mergeRoutes(List<KnowledgeModels.Route> primary,
                                                    List<KnowledgeModels.Route> secondary) {
        Map<String, KnowledgeModels.Route> merged = new LinkedHashMap<>();
        for (KnowledgeModels.Route route : primary) {
            merged.putIfAbsent(route.path(), route);
        }
        for (KnowledgeModels.Route route : secondary) {
            merged.putIfAbsent(route.path(), route);
        }
        return merged.values().stream().limit(6).toList();
    }

    private List<AssistantModels.RouteView> mergeRouteViews(List<AssistantModels.RouteView> primary,
                                                            List<KnowledgeModels.Route> secondary) {
        Map<String, AssistantModels.RouteView> merged = new LinkedHashMap<>();
        for (AssistantModels.RouteView route : primary) {
            merged.putIfAbsent(route.path(), route);
        }
        for (KnowledgeModels.Route route : secondary) {
            merged.putIfAbsent(route.path(),
                    new AssistantModels.RouteView(route.path(), route.title(), route.module()));
        }
        return merged.values().stream().limit(6).toList();
    }

    private List<KnowledgeModels.Route> mentionedRoutes(String content, List<KnowledgeModels.Route> permitted) {
        if (content == null || content.isEmpty() || permitted == null || permitted.isEmpty()) {
            return List.of();
        }
        List<KnowledgeModels.Route> matched = new ArrayList<>();
        for (KnowledgeModels.Route route : permitted) {
            if (route.title() != null && !route.title().isBlank() && content.contains(route.title())) {
                matched.add(route);
            }
        }
        return matched;
    }

    public String linkPageNames(String content, List<KnowledgeModels.Route> routes) {
        if (content == null || content.isEmpty() || routes == null || routes.isEmpty()) {
            return content;
        }
        List<KnowledgeModels.Route> sorted = new ArrayList<>();
        for (KnowledgeModels.Route route : routes) {
            if (route.title() != null && !route.title().isBlank()
                    && route.path() != null && !route.path().isBlank()) {
                sorted.add(route);
            }
        }
        sorted.sort(Comparator.comparingInt((KnowledgeModels.Route route) -> route.title().length()).reversed());
        if (sorted.isEmpty()) {
            return content;
        }
        String result = content;
        Map<String, String> placeholders = new LinkedHashMap<>();
        for (int index = 0; index < sorted.size(); index += 1) {
            KnowledgeModels.Route route = sorted.get(index);
            String title = route.title();
            String marker = "[" + title + "](" + route.path() + ")";
            String placeholder = "\uE000LINK" + index + "\uE001";
            if (result.contains(marker)) {
                result = result.replace(marker, placeholder);
                placeholders.put(placeholder, marker);
                continue;
            }
            String quoted = "“" + title + "”";
            if (result.contains(quoted)) {
                result = result.replace(quoted, "“" + placeholder + "”");
                placeholders.put(placeholder, marker);
                continue;
            }
            Pattern pattern = Pattern.compile(
                    "(?<![\\[“])" + Pattern.quote(title) + "(?![\\]”]\\()");
            String replaced = pattern.matcher(result).replaceAll(Matcher.quoteReplacement(placeholder));
            if (!replaced.equals(result)) {
                result = replaced;
                placeholders.put(placeholder, marker);
            }
        }
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            result = result.replace(entry.getKey(), entry.getValue());
        }
        return result;
    }

    public String sanitizeRouteLinks(String content, List<KnowledgeModels.Route> permitted) {
        if (content == null || content.isEmpty()) {
            return content;
        }
        Set<String> allowedPaths = new LinkedHashSet<>();
        if (permitted != null) {
            for (KnowledgeModels.Route route : permitted) {
                allowedPaths.add(route.path());
            }
        }
        Matcher matcher = Pattern.compile("\\[([^\\]]+)\\]\\((/(?!/)[^)\\s\\\\]*)\\)").matcher(content);
        StringBuffer buffer = new StringBuffer();
        while (matcher.find()) {
            String replacement = allowedPaths.contains(matcher.group(2))
                    ? matcher.group(0) : matcher.group(1);
            matcher.appendReplacement(buffer, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(buffer);
        return buffer.toString();
    }

    private List<KnowledgeModels.Route> relevantRoutes(List<KnowledgeModels.Route> permitted, String question,
                                                       String currentModule, int matchedModule) {
        if (permitted.isEmpty()) {
            return List.of();
        }
        String normalized = question == null ? "" : question.toLowerCase(Locale.ROOT);
        List<KnowledgeModels.Route> scored = new ArrayList<>();
        Map<String, Integer> scores = new LinkedHashMap<>();
        for (KnowledgeModels.Route route : permitted) {
            int score = 0;
            String title = route.title() == null ? "" : route.title().toLowerCase(Locale.ROOT);
            String module = route.module() == null ? "" : route.module().toLowerCase(Locale.ROOT);
            if (!title.isBlank() && normalized.contains(title)) {
                score += 5;
            }
            if (!module.isBlank() && normalized.contains(module)) {
                score += 4;
            }
            if (currentModule != null && currentModule.equals(route.module())) {
                score += 1;
            }
            if (score > 0) {
                scores.put(route.path(), score);
                scored.add(route);
            }
        }
        scored.sort(Comparator
                .comparingInt((KnowledgeModels.Route route) -> scores.getOrDefault(route.path(), 0)).reversed()
                .thenComparing(KnowledgeModels.Route::path));
        if (scored.isEmpty() && matchedModule > 0 && currentModule != null) {
            String finalHint = currentModule;
            scored = permitted.stream()
                    .filter(route -> finalHint.equals(route.module()))
                    .limit(2)
                    .toList();
        }
        return scored.stream().limit(2).toList();
    }

    private List<AssistantModels.RouteView> toRouteViews(List<KnowledgeModels.Route> routes) {
        return routes.stream()
                .map(route -> new AssistantModels.RouteView(route.path(), route.title(), route.module()))
                .toList();
    }

    private List<AssistantMessage> loadHistory(PrincipalContext principal, long sessionId, long excludeMessageId) {
        List<AssistantMessage> messages = messageStore.latestBySession(
                principal.tenantId(), principal.userId(), sessionId, HISTORY_ROUNDS * 2 + 1);
        List<AssistantMessage> filtered = new ArrayList<>();
        for (AssistantMessage message : messages) {
            if (!Long.valueOf(excludeMessageId).equals(message.id())) {
                filtered.add(message);
            }
        }
        if (filtered.size() > HISTORY_ROUNDS * 2) {
            return new ArrayList<>(filtered.subList(filtered.size() - HISTORY_ROUNDS * 2, filtered.size()));
        }
        return filtered;
    }

    private AssistantSession requireOwnedSession(PrincipalContext principal, String sessionId) {
        long id;
        try {
            id = Long.parseLong(sessionId);
        } catch (NumberFormatException ex) {
            throw AiException.notFound("Session not found");
        }
        AssistantSession session = sessionStore.findById(principal.tenantId(), id)
                .orElseThrow(() -> AiException.notFound("Session not found"));
        if (!session.userId().equals(principal.userId())
                || session.deleted()
                || !session.audience().equals(principal.audience())) {
            throw AiException.notFound("Session not found");
        }
        return session;
    }

    private AssistantMessage requireOwnedMessage(PrincipalContext principal, String messageId) {
        long id;
        try {
            id = Long.parseLong(messageId);
        } catch (NumberFormatException ex) {
            throw AiException.notFound("Message not found");
        }
        AssistantMessage message = messageStore.findById(principal.tenantId(), id)
                .orElseThrow(() -> AiException.notFound("Message not found"));
        if (!message.userId().equals(principal.userId())) {
            throw AiException.notFound("Message not found");
        }
        requireOwnedSession(principal, String.valueOf(message.sessionId()));
        return message;
    }

    private AssistantModels.SessionSummary toSummary(AssistantSession session) {
        return new AssistantModels.SessionSummary(
                String.valueOf(session.id()),
                session.title(),
                session.lastPagePath(),
                session.messageCount(),
                formatTime(session.createdAt()),
                formatTime(session.updatedAt())
        );
    }

    private AssistantModels.MessageView toMessageView(AssistantMessage message) {
        return new AssistantModels.MessageView(
                String.valueOf(message.id()),
                String.valueOf(message.sessionId()),
                message.role(),
                message.content(),
                message.pagePath(),
                readReferences(message.referencesJson()),
                readRoutes(message.routesJson()),
                message.model(),
                message.promptTokens(),
                message.completionTokens(),
                message.latencyMs(),
                message.fallbackMode(),
                message.feedback(),
                message.feedbackReason(),
                formatTime(message.createdAt())
        );
    }

    private List<AssistantModels.ReferenceView> readReferences(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() { });
        } catch (Exception ex) {
            return List.of();
        }
    }

    private List<AssistantModels.RouteView> readRoutes(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() { });
        } catch (Exception ex) {
            return List.of();
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            return "[]";
        }
    }

    private ObjectNode chatMessage(String role, String content) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("role", role);
        node.put("content", content == null ? "" : content);
        return node;
    }

    private ObjectNode toolMessage(String toolCallId, String content) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("role", "tool");
        node.put("tool_call_id", toolCallId);
        node.put("content", content);
        return node;
    }

    private String normalizeJson(String json) {
        if (json == null || json.isBlank()) {
            return "{}";
        }
        try {
            objectMapper.readTree(json);
            return json;
        } catch (Exception ex) {
            return "{}";
        }
    }

    private String sanitizeLlmOutput(String content) {
        return sanitizeLlmOutput(content, true);
    }

    private String sanitizeLlmOutput(String content, boolean trim) {
        String output = content == null ? "" : content;
        output = output.replaceAll(
                "(?i)\\b(?:select\\b[^;\\n]*?\\bfrom|insert\\b[^;\\n]*?\\binto|"
                        + "update\\b[^;\\n]*?\\bset|delete\\b[^;\\n]*?\\bfrom|"
                        + "(?:create|alter|drop)\\b[^;\\n]*?\\b(?:table|index|view|database|schema))"
                        + "\\b[^;\\n]*(?:;|$)", "");
        output = output.replaceAll("(?i)\\b[a-z]{2,5}_[a-z0-9_]{2,}\\b", "");
        output = output.replaceAll("(?i)/api/[a-z0-9_\\-/{}]+", "");
        return trim ? output.trim() : output;
    }

    private String excerpt(String content, int maxLength) {
        if (content == null) {
            return "";
        }
        String normalized = content
                .replaceAll("\\r\\n?", "\n")
                .replaceAll("[ \\t]+", " ")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
        if (normalized.length() <= maxLength) {
            return normalized;
        }
        return normalized.substring(0, maxLength).trim() + "…";
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        int codePoints = value.codePointCount(0, value.length());
        if (codePoints <= maxLength) {
            return value;
        }
        int end = value.offsetByCodePoints(0, maxLength);
        return value.substring(0, end);
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }

    private String formatTime(LocalDateTime time) {
        return time == null ? null : TIME_FORMAT.format(time);
    }

    private record OfflineReply(
            String content,
            List<AssistantModels.ReferenceView> references,
            List<AssistantModels.RouteView> routes,
            KnowledgeModels.UnsupportedItem unsupported,
            KnowledgeModels.SearchHit guard,
            List<KnowledgeModels.Route> allPermittedRoutes,
            boolean hasStrongHit
    ) {
    }

    private record AssistantReply(
            String content,
            List<AssistantModels.ReferenceView> references,
            List<AssistantModels.RouteView> routes,
            String model,
            int promptTokens,
            int completionTokens,
            String fallbackMode
    ) {
    }
}
