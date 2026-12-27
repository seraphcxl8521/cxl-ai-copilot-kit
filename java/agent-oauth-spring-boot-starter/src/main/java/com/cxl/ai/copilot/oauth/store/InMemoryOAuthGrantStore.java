package com.cxl.ai.copilot.oauth.store;

import com.cxl.ai.copilot.oauth.model.OAuthGrant;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public class InMemoryOAuthGrantStore implements OAuthGrantStore {

    private final ConcurrentMap<Long, OAuthGrant> grants = new ConcurrentHashMap<>();

    @Override
    public void save(OAuthGrant grant) {
        grants.put(grant.id(), grant);
    }

    @Override
    public Optional<OAuthGrant> findById(String tenantId, Long id) {
        OAuthGrant grant = id == null ? null : grants.get(id);
        if (grant == null || !grant.tenantId().equals(tenantId)) {
            return Optional.empty();
        }
        return Optional.of(grant);
    }

    @Override
    public Optional<OAuthGrant> findByRefreshTokenHash(String hash) {
        if (hash == null || hash.isBlank()) {
            return Optional.empty();
        }
        return grants.values().stream()
                .filter(grant -> hash.equals(grant.refreshTokenHash()))
                .findFirst();
    }

    @Override
    public synchronized boolean rotateRefreshToken(String tenantId, Long grantId, String expectedHash,
                                                   String nextHash, LocalDateTime now, LocalDateTime expiresAt) {
        OAuthGrant existing = grants.get(grantId);
        if (existing == null
                || !existing.tenantId().equals(tenantId)
                || !"ACTIVE".equals(existing.status())
                || existing.revokedAt() != null
                || !expectedHash.equals(existing.refreshTokenHash())) {
            return false;
        }
        OAuthGrant rotated = new OAuthGrant(
                existing.id(), existing.tenantId(), existing.userId(), existing.clientId(),
                existing.scopes(), existing.resourceScopes(), nextHash, existing.status(),
                expiresAt, now, existing.revokedAt(), existing.extraJson(),
                existing.createdAt(), now);
        grants.put(grantId, rotated);
        return true;
    }

    @Override
    public synchronized void markRevoked(String tenantId, Long grantId, LocalDateTime revokedAt) {
        OAuthGrant existing = grants.get(grantId);
        if (existing == null || !existing.tenantId().equals(tenantId)) {
            return;
        }
        grants.put(grantId, new OAuthGrant(
                existing.id(), existing.tenantId(), existing.userId(), existing.clientId(),
                existing.scopes(), existing.resourceScopes(), existing.refreshTokenHash(),
                "REVOKED", existing.expiresAt(), existing.lastUsedAt(), revokedAt,
                existing.extraJson(), existing.createdAt(), revokedAt));
    }

    @Override
    public synchronized void touchLastUsed(String tenantId, Long grantId, LocalDateTime usedAt) {
        OAuthGrant existing = grants.get(grantId);
        if (existing == null || !existing.tenantId().equals(tenantId)) {
            return;
        }
        grants.put(grantId, new OAuthGrant(
                existing.id(), existing.tenantId(), existing.userId(), existing.clientId(),
                existing.scopes(), existing.resourceScopes(), existing.refreshTokenHash(),
                existing.status(), existing.expiresAt(), usedAt, existing.revokedAt(),
                existing.extraJson(), existing.createdAt(), usedAt));
    }

    @Override
    public List<OAuthGrant> listByOwner(String tenantId, String userId) {
        return grants.values().stream()
                .filter(grant -> grant.tenantId().equals(tenantId) && grant.userId().equals(userId))
                .sorted(Comparator.comparing(OAuthGrant::createdAt,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .reversed()
                        .thenComparing(OAuthGrant::id, Comparator.reverseOrder()))
                .toList();
    }
}
