package com.cxl.ai.copilot.assistant.store;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public class InMemoryAssistantMessageStore implements AssistantMessageStore {

    private final ConcurrentMap<Long, AssistantMessage> messages = new ConcurrentHashMap<>();

    @Override
    public void save(AssistantMessage message) {
        messages.put(message.id(), message);
    }

    @Override
    public void updateFeedback(String tenantId, Long messageId, String feedback, String reason) {
        messages.computeIfPresent(messageId, (id, existing) -> {
            if (!existing.tenantId().equals(tenantId)) {
                return existing;
            }
            return existing.withFeedback(feedback, reason, LocalDateTime.now());
        });
    }

    @Override
    public Optional<AssistantMessage> findById(String tenantId, Long id) {
        AssistantMessage message = id == null ? null : messages.get(id);
        if (message == null || !message.tenantId().equals(tenantId)) {
            return Optional.empty();
        }
        return Optional.of(message);
    }

    @Override
    public List<AssistantMessage> listBySession(String tenantId, String userId, Long sessionId) {
        return messages.values().stream()
                .filter(message -> message.tenantId().equals(tenantId)
                        && message.userId().equals(userId)
                        && message.sessionId().equals(sessionId))
                .sorted(Comparator.comparing(AssistantMessage::createdAt,
                                Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(AssistantMessage::id))
                .toList();
    }

    @Override
    public List<AssistantMessage> latestBySession(String tenantId, String userId, Long sessionId, int limit) {
        List<AssistantMessage> all = listBySession(tenantId, userId, sessionId);
        if (limit <= 0 || all.size() <= limit) {
            return all;
        }
        return all.subList(all.size() - limit, all.size());
    }

    @Override
    public int deleteBySession(String tenantId, Long sessionId) {
        int removed = 0;
        for (AssistantMessage message : List.copyOf(messages.values())) {
            if (message.tenantId().equals(tenantId) && message.sessionId().equals(sessionId)) {
                if (messages.remove(message.id(), message)) {
                    removed += 1;
                }
            }
        }
        return removed;
    }
}
