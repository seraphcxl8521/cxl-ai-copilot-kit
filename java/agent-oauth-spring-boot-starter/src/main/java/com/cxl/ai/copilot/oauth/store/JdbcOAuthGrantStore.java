package com.cxl.ai.copilot.oauth.store;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.oauth.model.OAuthGrant;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class JdbcOAuthGrantStore implements OAuthGrantStore {

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public JdbcOAuthGrantStore(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public void save(OAuthGrant grant) {
        jdbcClient.sql("""
                INSERT INTO agt_oauth_grant (
                    id, tenant_id, user_id, client_id, scopes_json, resource_scopes_json,
                    refresh_token_hash, status, expires_at, last_used_at, revoked_at,
                    extra_json, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """)
                .params(grant.id(), grant.tenantId(), grant.userId(), grant.clientId(),
                        writeJson(grant.scopes()), writeJson(grant.resourceScopes()),
                        grant.refreshTokenHash(), grant.status(), timestamp(grant.expiresAt()),
                        timestamp(grant.lastUsedAt()), timestamp(grant.revokedAt()), grant.extraJson(),
                        timestamp(grant.createdAt()), timestamp(grant.updatedAt()))
                .update();
    }

    @Override
    public Optional<OAuthGrant> findById(String tenantId, Long id) {
        return jdbcClient.sql("SELECT * FROM agt_oauth_grant WHERE tenant_id = ? AND id = ?")
                .params(tenantId, id)
                .query(this::mapRow)
                .optional();
    }

    @Override
    public Optional<OAuthGrant> findByRefreshTokenHash(String hash) {
        if (hash == null || hash.isBlank()) {
            return Optional.empty();
        }
        return jdbcClient.sql("SELECT * FROM agt_oauth_grant WHERE refresh_token_hash = ? LIMIT 1")
                .params(hash)
                .query(this::mapRow)
                .optional();
    }

    @Override
    public boolean rotateRefreshToken(String tenantId, Long grantId, String expectedHash, String nextHash,
                                      LocalDateTime now, LocalDateTime expiresAt) {
        int rows = jdbcClient.sql("""
                UPDATE agt_oauth_grant
                SET refresh_token_hash = ?, last_used_at = ?, expires_at = ?, updated_at = ?
                WHERE tenant_id = ? AND id = ? AND refresh_token_hash = ? AND status = 'ACTIVE'
                """)
                .params(nextHash, timestamp(now), timestamp(expiresAt), timestamp(now),
                        tenantId, grantId, expectedHash)
                .update();
        return rows == 1;
    }

    @Override
    public void markRevoked(String tenantId, Long grantId, LocalDateTime revokedAt) {
        jdbcClient.sql("""
                UPDATE agt_oauth_grant
                SET status = 'REVOKED', revoked_at = ?, updated_at = ?
                WHERE tenant_id = ? AND id = ?
                """)
                .params(timestamp(revokedAt), timestamp(revokedAt), tenantId, grantId)
                .update();
    }

    @Override
    public void touchLastUsed(String tenantId, Long grantId, LocalDateTime usedAt) {
        jdbcClient.sql("""
                UPDATE agt_oauth_grant
                SET last_used_at = ?, updated_at = ?
                WHERE tenant_id = ? AND id = ?
                """)
                .params(timestamp(usedAt), timestamp(usedAt), tenantId, grantId)
                .update();
    }

    @Override
    public List<OAuthGrant> listByOwner(String tenantId, String userId) {
        return jdbcClient.sql("""
                SELECT * FROM agt_oauth_grant
                WHERE tenant_id = ? AND user_id = ?
                ORDER BY created_at DESC, id DESC
                """)
                .params(tenantId, userId)
                .query(this::mapRow)
                .list();
    }

    private OAuthGrant mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new OAuthGrant(
                rs.getLong("id"),
                rs.getString("tenant_id"),
                rs.getString("user_id"),
                rs.getString("client_id"),
                readStringList(rs.getString("scopes_json")),
                readMap(rs.getString("resource_scopes_json")),
                rs.getString("refresh_token_hash"),
                rs.getString("status"),
                localDateTime(rs, "expires_at"),
                localDateTime(rs, "last_used_at"),
                localDateTime(rs, "revoked_at"),
                rs.getString("extra_json"),
                localDateTime(rs, "created_at"),
                localDateTime(rs, "updated_at")
        );
    }

    private List<String> readStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(json, new TypeReference<List<String>>() { });
            return parsed == null ? List.of() : List.copyOf(parsed);
        } catch (Exception ex) {
            return List.of();
        }
    }

    private Map<String, List<String>> readMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, List<String>> parsed = objectMapper.readValue(
                    json, new TypeReference<Map<String, List<String>>>() { });
            return parsed == null ? Map.of() : parsed;
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize OAuth grant metadata", ex);
        }
    }

    private static Timestamp timestamp(LocalDateTime value) {
        return value == null ? null : Timestamp.valueOf(value);
    }

    private static LocalDateTime localDateTime(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }
}
