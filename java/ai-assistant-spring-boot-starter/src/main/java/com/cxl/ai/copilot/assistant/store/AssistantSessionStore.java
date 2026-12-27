package com.cxl.ai.copilot.assistant.store;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface AssistantSessionStore {
    void save(AssistantSession session);

    void update(AssistantSession session);

    Optional<AssistantSession> findById(String tenantId, Long id);

    List<AssistantSession> listActive(String tenantId, String userId, String audience);

    int purgeExpired(LocalDateTime before);
}
