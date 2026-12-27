package com.cxl.ai.copilot.assistant.store;

import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public class JdbcAssistantSessionStore implements AssistantSessionStore {

    private final JdbcClient jdbcClient;

    public JdbcAssistantSessionStore(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void save(AssistantSession session) {
        jdbcClient.sql("""
                INSERT INTO ai_assistant_session (
                    id, tenant_id, user_id, audience, title, last_page_path,
                    message_count, deleted, extra_json, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """)
                .params(session.id(), session.tenantId(), session.userId(), session.audience(),
                        session.title(), session.lastPagePath(), session.messageCount(), session.deleted(),
                        session.extraJson(), timestamp(session.createdAt()), timestamp(session.updatedAt()))
                .update();
    }

    @Override
    public void update(AssistantSession session) {
        jdbcClient.sql("""
                UPDATE ai_assistant_session
                SET title = ?, last_page_path = ?, message_count = ?, deleted = ?, updated_at = ?
                WHERE tenant_id = ? AND id = ?
                """)
                .params(session.title(), session.lastPagePath(), session.messageCount(), session.deleted(),
                        timestamp(session.updatedAt()), session.tenantId(), session.id())
                .update();
    }

    @Override
    public Optional<AssistantSession> findById(String tenantId, Long id) {
        return jdbcClient.sql("SELECT * FROM ai_assistant_session WHERE tenant_id = ? AND id = ?")
                .params(tenantId, id)
                .query(this::mapRow)
                .optional();
    }

    @Override
    public List<AssistantSession> listActive(String tenantId, String userId, String audience) {
        return jdbcClient.sql("""
                SELECT * FROM ai_assistant_session
                WHERE tenant_id = ? AND user_id = ? AND audience = ? AND deleted = FALSE
                ORDER BY updated_at DESC, id DESC
                """)
                .params(tenantId, userId, audience)
                .query(this::mapRow)
                .list();
    }

    @Override
    public int purgeExpired(LocalDateTime before) {
        List<ExpiredSession> expired = jdbcClient.sql("""
                SELECT id, tenant_id FROM ai_assistant_session
                WHERE COALESCE(updated_at, created_at) < ?
                """)
                .params(timestamp(before))
                .query((rs, rowNum) -> new ExpiredSession(rs.getLong("id"), rs.getString("tenant_id")))
                .list();
        int removed = 0;
        for (ExpiredSession session : expired) {
            jdbcClient.sql("DELETE FROM ai_assistant_message WHERE tenant_id = ? AND session_id = ?")
                    .params(session.tenantId(), session.id())
                    .update();
            removed += jdbcClient.sql("DELETE FROM ai_assistant_session WHERE tenant_id = ? AND id = ?")
                    .params(session.tenantId(), session.id())
                    .update();
        }
        return removed;
    }

    private record ExpiredSession(long id, String tenantId) {
    }

    private AssistantSession mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new AssistantSession(
                rs.getLong("id"),
                rs.getString("tenant_id"),
                rs.getString("user_id"),
                rs.getString("audience"),
                rs.getString("title"),
                rs.getString("last_page_path"),
                rs.getInt("message_count"),
                rs.getBoolean("deleted"),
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
