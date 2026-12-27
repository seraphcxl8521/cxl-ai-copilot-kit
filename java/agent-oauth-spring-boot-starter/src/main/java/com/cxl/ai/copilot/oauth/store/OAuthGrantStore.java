package com.cxl.ai.copilot.oauth.store;

import com.cxl.ai.copilot.oauth.model.OAuthGrant;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface OAuthGrantStore {
    void save(OAuthGrant grant);

    Optional<OAuthGrant> findById(String tenantId, Long id);

    Optional<OAuthGrant> findByRefreshTokenHash(String hash);

    boolean rotateRefreshToken(String tenantId, Long grantId, String expectedHash, String nextHash,
                               LocalDateTime now, LocalDateTime expiresAt);

    void markRevoked(String tenantId, Long grantId, LocalDateTime revokedAt);

    void touchLastUsed(String tenantId, Long grantId, LocalDateTime usedAt);

    List<OAuthGrant> listByOwner(String tenantId, String userId);
}
