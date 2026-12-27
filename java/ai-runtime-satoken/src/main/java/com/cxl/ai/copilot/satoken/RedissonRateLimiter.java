package com.cxl.ai.copilot.satoken;

import com.cxl.ai.copilot.core.security.AiRateLimiter;
import org.redisson.api.RScoredSortedSet;
import org.redisson.api.RedissonClient;

import java.time.Duration;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * 基于 Redisson 有序集合的滑动窗口限流器。
 */
public class RedissonRateLimiter implements AiRateLimiter {

    private final RedissonClient redissonClient;
    private final String keyPrefix;
    private final LongSupplier clockMillis;

    public RedissonRateLimiter(RedissonClient redissonClient) {
        this(redissonClient, "cxl:ai:rate:");
    }

    public RedissonRateLimiter(RedissonClient redissonClient, String keyPrefix) {
        this(redissonClient, keyPrefix, System::currentTimeMillis);
    }

    public RedissonRateLimiter(RedissonClient redissonClient, String keyPrefix, LongSupplier clockMillis) {
        this.redissonClient = redissonClient;
        this.keyPrefix = keyPrefix == null || keyPrefix.isBlank() ? "cxl:ai:rate:" : keyPrefix;
        this.clockMillis = clockMillis;
    }

    @Override
    public Decision tryAcquire(String key, int limit, int windowSeconds) {
        if (key == null || key.isBlank()) {
            return Decision.deny(Math.max(1, windowSeconds));
        }
        int effectiveLimit = Math.max(0, limit);
        int effectiveWindow = Math.max(1, windowSeconds);
        long now = clockMillis.getAsLong();
        long windowMillis = effectiveWindow * 1000L;
        double windowStart = now - windowMillis;
        RScoredSortedSet<String> window = redissonClient.getScoredSortedSet(keyPrefix + key);
        window.removeRangeByScore(Double.NEGATIVE_INFINITY, true, windowStart, true);
        int count = window.count(windowStart, false, Double.POSITIVE_INFINITY, true);
        if (effectiveLimit == 0 || count >= effectiveLimit) {
            Double oldest = window.firstScore();
            long oldestMillis = oldest == null ? now : oldest.longValue();
            long retryMillis = Math.max(1L, windowMillis - (now - oldestMillis));
            long retrySeconds = Math.max(1L, (retryMillis + 999L) / 1000L);
            return Decision.deny(retrySeconds);
        }
        window.add((double) now, UUID.randomUUID().toString());
        window.expire(Duration.ofSeconds(Math.max(effectiveWindow * 2L, 60L)));
        return Decision.allow(Math.max(0, effectiveLimit - count - 1));
    }
}
