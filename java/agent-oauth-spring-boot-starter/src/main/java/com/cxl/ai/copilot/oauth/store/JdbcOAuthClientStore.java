package com.cxl.ai.copilot.oauth.store;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.oauth.model.OAuthClient;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public class JdbcOAuthClientStore implements OAuthClientStore {

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public JdbcOAuthClientStore(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<OAuthClient> findByClientId(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            return Optional.empty();
        }
        return jdbcClient.sql("SELECT * FROM agt_oauth_client WHERE client_id = ? LIMIT 1")
                .params(clientId)
                .query(this::mapRow)
                .optional();
    }

    @Override
    public void save(OAuthClient client) {
        jdbcClient.sql("""
                INSERT INTO agt_oauth_client (
                    id, tenant_id, client_id, client_name, redirect_uris_json,
                    allowed_scopes_json, dcr_registered, status, extra_json,
                    created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """)
                .params(client.id(), client.tenantId(), client.clientId(), client.clientName(),
                        writeJson(client.redirectUris()), writeJson(client.allowedScopes()),
                        client.dcrRegistered(), client.status(), client.extraJson(),
                        timestamp(client.createdAt()), timestamp(client.updatedAt()))
                .update();
    }

    @Override
    public List<OAuthClient> findByClientIds(Collection<String> clientIds) {
        if (clientIds == null || clientIds.isEmpty()) {
            return List.of();
        }
        List<String> ids = clientIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(", ", Collections.nCopies(ids.size(), "?"));
        return jdbcClient.sql("SELECT * FROM agt_oauth_client WHERE client_id IN (" + placeholders + ")")
                .params(ids)
                .query(this::mapRow)
                .list();
    }

    private OAuthClient mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new OAuthClient(
                rs.getLong("id"),
                rs.getString("tenant_id"),
                rs.getString("client_id"),
                rs.getString("client_name"),
                readStringList(rs.getString("redirect_uris_json")),
                readStringList(rs.getString("allowed_scopes_json")),
                rs.getBoolean("dcr_registered"),
                rs.getString("status"),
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

    private String writeJson(List<String> values) {
        try {
            return objectMapper.writeValueAsString(values == null ? List.of() : values);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize OAuth client metadata", ex);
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
