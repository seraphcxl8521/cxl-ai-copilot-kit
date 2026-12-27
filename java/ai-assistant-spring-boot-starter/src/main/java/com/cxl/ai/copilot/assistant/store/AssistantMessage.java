package com.cxl.ai.copilot.assistant.store;

import java.time.LocalDateTime;

public record AssistantMessage(
        Long id,
        String tenantId,
        Long sessionId,
        String userId,
        String role,
        String content,
        String pagePath,
        String referencesJson,
        String routesJson,
        String model,
        int promptTokens,
        int completionTokens,
        int latencyMs,
        String fallbackMode,
        String feedback,
        String feedbackReason,
        String extraJson,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
    public AssistantMessage withFeedback(String nextFeedback, String nextReason, LocalDateTime now) {
        return new AssistantMessage(id, tenantId, sessionId, userId, role, content, pagePath,
                referencesJson, routesJson, model, promptTokens, completionTokens, latencyMs,
                fallbackMode, nextFeedback, nextReason, extraJson, createdAt, now);
    }
}
