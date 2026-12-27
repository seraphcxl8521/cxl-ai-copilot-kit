package com.cxl.ai.copilot.assistant.store;

import java.util.List;
import java.util.Optional;

public interface AssistantMessageStore {
    void save(AssistantMessage message);

    void updateFeedback(String tenantId, Long messageId, String feedback, String reason);

    Optional<AssistantMessage> findById(String tenantId, Long id);

    List<AssistantMessage> listBySession(String tenantId, String userId, Long sessionId);

    List<AssistantMessage> latestBySession(String tenantId, String userId, Long sessionId, int limit);

    int deleteBySession(String tenantId, Long sessionId);
}
