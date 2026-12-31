package com.cxl.ai.copilot.core.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 纯 JDK HttpClient + Jackson 的 OpenAI 兼容客户端：支持流式 SSE、tool_calls 增量拼装、首字与总超时、非流式调用。
 */
public class OpenAiCompatClient {

    private final OpenAiCompatConfig config;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public OpenAiCompatClient(OpenAiCompatConfig config, ObjectMapper objectMapper) {
        this(config, objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.min(10, Math.max(1, config.getTimeoutSeconds()))))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
    }

    public OpenAiCompatClient(OpenAiCompatConfig config, ObjectMapper objectMapper, HttpClient httpClient) {
        this.config = config;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    public record ToolSpec(String name, String description, Map<String, Object> parameters) {
    }

    public record ChatResult(
            String content,
            String finishReason,
            int promptTokens,
            int completionTokens,
            List<ToolCall> toolCalls,
            boolean streamed
    ) {
    }

    public record ToolCall(String id, String name, String argumentsJson) {
    }

    public interface StreamListener {
        void onDelta(String delta);

        default void onToolCalls(List<ToolCall> toolCalls) {
        }
    }

    public boolean isConfigured() {
        return config.isOnline();
    }

    public OpenAiCompatConfig config() {
        return config;
    }

    public ChatResult completeStreaming(List<ObjectNode> messages, List<ToolSpec> tools, StreamListener listener) {
        ObjectNode requestBody = buildRequest(messages, tools, true);
        HttpRequest request = buildRequest(requestBody);
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(Math.max(1, config.getTimeoutSeconds()));
        long firstTokenDeadline = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(Math.max(1, config.getFirstTokenTimeoutSeconds()));
        AtomicBoolean sawDelta = new AtomicBoolean(false);
        StringBuilder content = new StringBuilder();
        StringBuilder finishReason = new StringBuilder();
        int[] tokens = new int[2];
        Map<Integer, StringBuilder> toolCallIds = new LinkedHashMap<>();
        Map<Integer, StringBuilder> toolCallNames = new LinkedHashMap<>();
        Map<Integer, StringBuilder> toolCallArgs = new LinkedHashMap<>();

        ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "cxl-ai-llm-stream");
            thread.setDaemon(true);
            return thread;
        });
        try {
            HttpResponse<InputStream> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String errorBody = readAll(response.body());
                throw new LlmException("LLM HTTP " + response.statusCode() + ": "
                        + errorBody.substring(0, Math.min(300, errorBody.length())));
            }
            InputStream responseBody = response.body();
            CompletableFuture<Void> reading = CompletableFuture.runAsync(() -> {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(responseBody, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (System.nanoTime() > deadlineNanos) {
                            throw new LlmException("LLM total timeout exceeded");
                        }
                        if (!line.startsWith("data:")) {
                            continue;
                        }
                        String payload = line.substring(5).trim();
                        if (payload.isEmpty() || "[DONE]".equals(payload)) {
                            continue;
                        }
                        JsonNode node = objectMapper.readTree(payload);
                        JsonNode usage = node.path("usage");
                        if (!usage.isMissingNode() && !usage.isNull()) {
                            tokens[0] = usage.path("prompt_tokens").asInt(tokens[0]);
                            tokens[1] = usage.path("completion_tokens").asInt(tokens[1]);
                        }
                        JsonNode choices = node.path("choices");
                        if (!choices.isArray() || choices.isEmpty()) {
                            continue;
                        }
                        JsonNode choice = choices.get(0);
                        JsonNode delta = choice.path("delta");
                        String text = delta.path("content").asText("");
                        if (!text.isEmpty()) {
                            content.append(text);
                            sawDelta.set(true);
                            if (listener != null) {
                                listener.onDelta(text);
                            }
                        }
                        JsonNode toolCalls = delta.path("tool_calls");
                        if (toolCalls.isArray() && !toolCalls.isEmpty()) {
                            sawDelta.set(true);
                            for (JsonNode call : toolCalls) {
                                int index = call.path("index").asInt(0);
                                if (call.hasNonNull("id")) {
                                    toolCallIds.computeIfAbsent(index, ignored -> new StringBuilder())
                                            .append(call.path("id").asText());
                                }
                                JsonNode function = call.path("function");
                                if (function.hasNonNull("name")) {
                                    toolCallNames.computeIfAbsent(index, ignored -> new StringBuilder())
                                            .append(function.path("name").asText());
                                }
                                if (function.hasNonNull("arguments")) {
                                    toolCallArgs.computeIfAbsent(index, ignored -> new StringBuilder())
                                            .append(function.path("arguments").asText());
                                }
                            }
                        }
                        String finish = choice.path("finish_reason").asText("");
                        if (!finish.isEmpty()) {
                            finishReason.setLength(0);
                            finishReason.append(finish);
                        }
                    }
                } catch (IOException ex) {
                    throw new LlmException("LLM stream read failed: " + ex.getMessage(), ex);
                }
            }, executor);
            while (!reading.isDone()) {
                if (System.nanoTime() > deadlineNanos) {
                    closeQuietly(responseBody);
                    reading.cancel(true);
                    throw new LlmException("LLM total timeout exceeded");
                }
                if (!sawDelta.get() && System.nanoTime() > firstTokenDeadline) {
                    closeQuietly(responseBody);
                    reading.cancel(true);
                    throw new LlmException("LLM first token timeout exceeded");
                }
                try {
                    reading.get(100, TimeUnit.MILLISECONDS);
                } catch (TimeoutException ignored) {
                    // keep waiting until deadline
                }
            }
            reading.get();
            List<ToolCall> calls = new ArrayList<>();
            java.util.Set<Integer> callIndices = new java.util.TreeSet<>();
            callIndices.addAll(toolCallIds.keySet());
            callIndices.addAll(toolCallNames.keySet());
            callIndices.addAll(toolCallArgs.keySet());
            for (Integer index : callIndices) {
                String id = toolCallIds.get(index).toString();
                String name = toolCallNames.getOrDefault(index, new StringBuilder()).toString();
                String args = toolCallArgs.getOrDefault(index, new StringBuilder()).toString();
                if (!name.isBlank()) {
                    calls.add(new ToolCall(id.isBlank() ? "call_" + index : id, name, args));
                }
            }
            if (listener != null && !calls.isEmpty()) {
                listener.onToolCalls(calls);
            }
            return new ChatResult(content.toString(), finishReason.toString(),
                    tokens[0], tokens[1], calls, true);
        } catch (LlmException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new LlmException("LLM request interrupted", ex);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof LlmException llm) {
                throw llm;
            }
            throw new LlmException("LLM request failed: " + ex.getMessage(), ex);
        } catch (IOException ex) {
            throw new LlmException("LLM request failed: " + ex.getMessage(), ex);
        } finally {
            executor.shutdownNow();
        }
    }

    public ChatResult complete(List<ObjectNode> messages, List<ToolSpec> tools) {
        ObjectNode requestBody = buildRequest(messages, tools, false);
        HttpRequest request = buildRequest(requestBody);
        try {
            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new LlmException("LLM HTTP " + response.statusCode());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode choice = root.path("choices").path(0);
            JsonNode message = choice.path("message");
            String content = message.path("content").asText("");
            List<ToolCall> toolCalls = new ArrayList<>();
            JsonNode calls = message.path("tool_calls");
            if (calls.isArray()) {
                for (JsonNode call : calls) {
                    toolCalls.add(new ToolCall(
                            call.path("id").asText("call"),
                            call.path("function").path("name").asText(""),
                            call.path("function").path("arguments").asText("{}")
                    ));
                }
            }
            JsonNode usage = root.path("usage");
            return new ChatResult(
                    content,
                    choice.path("finish_reason").asText(""),
                    usage.path("prompt_tokens").asInt(0),
                    usage.path("completion_tokens").asInt(0),
                    toolCalls,
                    false
            );
        } catch (LlmException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new LlmException("LLM request interrupted", ex);
        } catch (IOException ex) {
            throw new LlmException("LLM request failed: " + ex.getMessage(), ex);
        }
    }

    private ObjectNode buildRequest(List<ObjectNode> messages, List<ToolSpec> tools, boolean stream) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", config.effectiveModel());
        root.put("stream", stream);
        root.put("max_tokens", Math.max(1, config.getMaxTokens()));
        root.put("temperature", config.getTemperature());
        ArrayNode messageArray = root.putArray("messages");
        for (ObjectNode message : messages) {
            messageArray.add(message);
        }
        if (tools != null && !tools.isEmpty()) {
            ArrayNode toolArray = root.putArray("tools");
            for (ToolSpec spec : tools) {
                ObjectNode tool = toolArray.addObject();
                tool.put("type", "function");
                ObjectNode function = tool.putObject("function");
                function.put("name", spec.name());
                function.put("description", spec.description());
                function.set("parameters", objectMapper.valueToTree(spec.parameters()));
            }
        }
        return root;
    }

    private HttpRequest buildRequest(ObjectNode body) {
        String baseUrl = config.effectiveBaseUrl();
        String normalizedBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String customPath = config.getChatCompletionsPath();
        String endpoint;
        if (customPath != null && !customPath.isBlank()) {
            String path = customPath.trim();
            endpoint = normalizedBase + (path.startsWith("/") ? path : "/" + path);
        } else {
            endpoint = normalizedBase.endsWith("/v1")
                    ? normalizedBase + "/chat/completions"
                    : normalizedBase + "/v1/chat/completions";
        }
        try {
            return HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(Math.max(1, config.getTimeoutSeconds())))
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream, application/json")
                    .header("Authorization", "Bearer " + config.effectiveApiKey())
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body),
                            StandardCharsets.UTF_8))
                    .build();
        } catch (Exception ex) {
            throw new LlmException("Invalid LLM endpoint: " + ex.getMessage(), ex);
        }
    }

    private String readAll(InputStream stream) {
        try (stream) {
            return new String(stream.readNBytes(4096), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return "";
        }
    }

    private static void closeQuietly(InputStream stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
            // best effort to unblock a stalled reader
        }
    }

    public static class LlmException extends RuntimeException {
        public LlmException(String message) {
            super(message);
        }

        public LlmException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
