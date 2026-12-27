package com.cxl.ai.copilot.core.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiCompatClientTest {

    private HttpServer server;
    private String baseUrl;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private volatile String lastAuthorization;
    private volatile boolean failRequest;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", this::handle);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        lastAuthorization = exchange.getRequestHeaders().getFirst("Authorization");
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        if (failRequest) {
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
            return;
        }
        boolean stream = body.contains("\"stream\":true");
        if (stream) {
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            String payload = String.join("\n",
                    "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}",
                    "data: {\"choices\":[{\"delta\":{\"content\":\"，世界\"}}]}",
                    "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"function\":{\"name\":\"search_docs\",\"arguments\":\"{\\\"query\\\":\"}}]}}]}",
                    "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"\\\"订单\\\"}\"}}]}}]}",
                    "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}",
                    "data: [DONE]",
                    "") ;
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload.getBytes(StandardCharsets.UTF_8));
            }
            exchange.close();
            return;
        }
        String json = "{\"choices\":[{\"message\":{\"content\":\"直接回答\",\"tool_calls\":[{\"id\":\"call_x\",\"function\":{\"name\":\"lookup\",\"arguments\":\"{}\"}}]},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":4}}";
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Test
    void streamingAssemblesContentToolCallsAndUsage() {
        OpenAiCompatConfig config = new OpenAiCompatConfig(baseUrl, "test-key", "test-model", 500, 10, 5);
        OpenAiCompatClient client = new OpenAiCompatClient(config, objectMapper);
        assertTrue(client.isConfigured());

        List<String> deltas = new ArrayList<>();
        List<OpenAiCompatClient.ToolCall> streamedCalls = new ArrayList<>();
        OpenAiCompatClient.StreamListener listener = new OpenAiCompatClient.StreamListener() {
            @Override
            public void onDelta(String delta) {
                deltas.add(delta);
            }

            @Override
            public void onToolCalls(List<OpenAiCompatClient.ToolCall> toolCalls) {
                streamedCalls.addAll(toolCalls);
            }
        };
        ObjectNode message = objectMapper.createObjectNode();
        message.put("role", "user");
        message.put("content", "hi");

        OpenAiCompatClient.ChatResult result = client.completeStreaming(
                List.of(message),
                List.of(new OpenAiCompatClient.ToolSpec("search_docs", "检索", Map.of("type", "object"))),
                listener);

        assertEquals("Bearer test-key", lastAuthorization);
        assertEquals("你好，世界", result.content());
        assertEquals(List.of("你好", "，世界"), deltas);
        assertTrue(result.streamed());
        assertEquals("tool_calls", result.finishReason());
        assertEquals(10, result.promptTokens());
        assertEquals(5, result.completionTokens());
        assertEquals(1, result.toolCalls().size());
        assertEquals("call_1", result.toolCalls().get(0).id());
        assertEquals("search_docs", result.toolCalls().get(0).name());
        assertEquals("{\"query\":\"订单\"}", result.toolCalls().get(0).argumentsJson());
        assertEquals(result.toolCalls(), streamedCalls);
    }

    @Test
    void nonStreamingCallAndHttpError() {
        OpenAiCompatConfig config = new OpenAiCompatConfig(baseUrl + "/v1", "test-key", "test-model", 500, 10, 5);
        OpenAiCompatClient client = new OpenAiCompatClient(config, objectMapper);
        ObjectNode message = objectMapper.createObjectNode();
        message.put("role", "user");
        message.put("content", "hi");

        OpenAiCompatClient.ChatResult result = client.complete(List.of(message), List.of());
        assertFalse(result.streamed());
        assertEquals("直接回答", result.content());
        assertEquals(1, result.toolCalls().size());
        assertEquals(3, result.promptTokens());

        failRequest = true;
        assertThrows(OpenAiCompatClient.LlmException.class, () -> client.complete(List.of(message), List.of()));
    }

    @Test
    void unconfiguredClientIsOffline() {
        OpenAiCompatClient client = new OpenAiCompatClient(new OpenAiCompatConfig(), objectMapper);
        assertFalse(client.isConfigured());
    }
}
