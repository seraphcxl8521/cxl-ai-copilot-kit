package com.cxl.ai.copilot.assistant.store;

import java.time.LocalDateTime;

public record AssistantSession(
        Long id,
        String tenantId,
        String userId,
        String audience,
        String title,
        String lastPagePath,
        int messageCount,
        boolean deleted,
        String extraJson,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
    public AssistantSession withState(String nextTitle, String nextLastPagePath, int nextMessageCount,
                                      LocalDateTime now) {
        return new AssistantSession(id, tenantId, userId, audience, nextTitle, nextLastPagePath,
                nextMessageCount, deleted, extraJson, createdAt, now);
    }

    public AssistantSession markDeleted(LocalDateTime now) {
        return new AssistantSession(id, tenantId, userId, audience, title, lastPagePath,
                messageCount, true, extraJson, createdAt, now);
    }
}
