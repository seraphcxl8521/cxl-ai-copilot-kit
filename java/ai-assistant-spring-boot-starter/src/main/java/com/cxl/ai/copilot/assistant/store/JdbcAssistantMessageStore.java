package com.cxl.ai.copilot.assistant.store;

import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

public class JdbcAssistantMessageStore implements AssistantMessageStore {

    private final JdbcClient jdbcClient;

    public JdbcAssistantMessageStore(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void save(AssistantMessage message) {
        jdbcClient.sql("""
                INSERT INTO ai_assistant_message (
                    id, tenant_id, session_id, user_id, role, content, page_path,
                    references_json, routes_json, model, prompt_tokens, completion_tokens,
                    latency_ms, fallback_mode, feedback, feedback_reason, extra_json,
                    created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """)
                .params(message.id(), message.tenantId(), message.sessionId(), message.userId(),
                        message.role(), message.content(), message.pagePath(), message.referencesJson(),
                        message.routesJson(), message.model(), message.promptTokens(), message.completionTokens(),
                        message.latencyMs(), message.fallbackMode(), message.feedback(), message.feedbackReason(),
                        message.extraJson(), timestamp(message.createdAt()), timestamp(message.updatedAt()))
                .update();
    }

    @Override
    public void updateFeedback(String tenantId, Long messageId, String feedback, String reason) {
        jdbcClient.sql("""
                UPDATE ai_assistant_message
                SET feedback = ?, feedback_reason = ?, updated_at = ?
                WHERE tenant_id = ? AND id = ?
                """)
                .params(feedback, reason, timestamp(LocalDateTime.now()), tenantId, messageId)
                .update();
    }

    @Override
    public Optional<AssistantMessage> findById(String tenantId, Long id) {
        return jdbcClient.sql("SELECT * FROM ai_assistant_message WHERE tenant_id = ? AND id = ?")
                .params(tenantId, id)
                .query(this::mapRow)
                .optional();
    }

    @Override
    public List<AssistantMessage> listBySession(String tenantId, String userId, Long sessionId) {
        return jdbcClient.sql("""
                SELECT * FROM ai_assistant_message
                WHERE tenant_id = ? AND user_id = ? AND session_id = ?
                ORDER BY created_at ASC, id ASC
                """)
                .params(tenantId, userId, sessionId)
                .query(this::mapRow)
                .list();
    }

    @Override
    public List<AssistantMessage> latestBySession(String tenantId, String userId, Long sessionId, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        List<AssistantMessage> rows = jdbcClient.sql("""
                SELECT * FROM ai_assistant_message
                WHERE tenant_id = ? AND user_id = ? AND session_id = ?
                ORDER BY created_at DESC, id DESC
                LIMIT ?
                """)
                .params(tenantId, userId, sessionId, limit)
                .query(this::mapRow)
                .list();
        List<AssistantMessage> ordered = new ArrayList<>(rows);
        Collections.reverse(ordered);
        return ordered;
    }

    @Override
    public int deleteBySession(String tenantId, Long sessionId) {
        return jdbcClient.sql("DELETE FROM ai_assistant_message WHERE tenant_id = ? AND session_id = ?")
                .params(tenantId, sessionId)
                .update();
    }

    private AssistantMessage mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new AssistantMessage(
                rs.getLong("id"),
                rs.getString("tenant_id"),
                rs.getLong("session_id"),
                rs.getString("user_id"),
                rs.getString("role"),
                rs.getString("content"),
                rs.getString("page_path"),
                rs.getString("references_json"),
                rs.getString("routes_json"),
                rs.getString("model"),
                rs.getInt("prompt_tokens"),
                rs.getInt("completion_tokens"),
                rs.getInt("latency_ms"),
                rs.getString("fallback_mode"),
                rs.getString("feedback"),
                rs.getString("feedback_reason"),
                rs.getString("extra_json"),
                localDateTime(rs, "created_at"),
                localDateTime(rs, "updated_at")
        );
    }

    private static Timestamp timestamp(LocalDateTime value) {
        return value == null ? null : Timestamp.valueOf(value);
    }

    private static LocalDateTime localDateTime(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }
}
