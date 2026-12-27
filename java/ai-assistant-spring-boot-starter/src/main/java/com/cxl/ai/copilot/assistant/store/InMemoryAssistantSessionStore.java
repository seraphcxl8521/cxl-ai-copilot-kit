package com.cxl.ai.copilot.assistant.store;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public class InMemoryAssistantSessionStore implements AssistantSessionStore {

    private final ConcurrentMap<Long, AssistantSession> sessions = new ConcurrentHashMap<>();
    private final AssistantMessageStore messageStore;

    public InMemoryAssistantSessionStore() {
        this(null);
    }

    public InMemoryAssistantSessionStore(AssistantMessageStore messageStore) {
        this.messageStore = messageStore;
    }

    @Override
    public void save(AssistantSession session) {
        sessions.put(session.id(), session);
    }

    @Override
    public void update(AssistantSession session) {
        sessions.put(session.id(), session);
    }

    @Override
    public Optional<AssistantSession> findById(String tenantId, Long id) {
        AssistantSession session = id == null ? null : sessions.get(id);
        if (session == null || !session.tenantId().equals(tenantId)) {
            return Optional.empty();
        }
        return Optional.of(session);
    }

    @Override
    public List<AssistantSession> listActive(String tenantId, String userId, String audience) {
        return sessions.values().stream()
                .filter(session -> session.tenantId().equals(tenantId)
                        && session.userId().equals(userId)
                        && session.audience().equals(audience)
                        && !session.deleted())
                .sorted(Comparator.comparing(AssistantSession::updatedAt,
                                Comparator.nullsFirst(Comparator.naturalOrder()))
                        .reversed()
                        .thenComparing(AssistantSession::id, Comparator.reverseOrder()))
                .toList();
    }

    @Override
    public int purgeExpired(LocalDateTime before) {
        int removed = 0;
        for (AssistantSession session : List.copyOf(sessions.values())) {
            LocalDateTime reference = session.updatedAt() != null ? session.updatedAt() : session.createdAt();
            if (reference != null && reference.isBefore(before)) {
                if (messageStore != null) {
                    messageStore.deleteBySession(session.tenantId(), session.id());
                }
                if (sessions.remove(session.id(), session)) {
                    removed += 1;
                }
            }
        }
        return removed;
    }
}
