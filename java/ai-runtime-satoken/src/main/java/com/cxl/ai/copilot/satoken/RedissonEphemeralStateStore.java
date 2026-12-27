package com.cxl.ai.copilot.satoken;

import com.cxl.ai.copilot.core.security.EphemeralStateStore;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;

import java.time.Duration;
import java.util.Optional;

public class RedissonEphemeralStateStore implements EphemeralStateStore {
    private final RedissonClient redissonClient;
    private final String keyPrefix;

    public RedissonEphemeralStateStore(RedissonClient redissonClient) {
        this(redissonClient, "cxl:ai:state:");
    }

    public RedissonEphemeralStateStore(RedissonClient redissonClient, String keyPrefix) {
        this.redissonClient = redissonClient;
        this.keyPrefix = keyPrefix == null || keyPrefix.isBlank() ? "cxl:ai:state:" : keyPrefix;
    }

    @Override
    public void put(String key, String value, Duration ttl) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("State key must not be blank");
        }
        RBucket<String> bucket = redissonClient.getBucket(keyPrefix + key);
        if (ttl == null) {
            bucket.set(value);
        } else {
            bucket.set(value, ttl);
        }
    }

    @Override
    public Optional<String> consume(String key) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        RBucket<String> bucket = redissonClient.getBucket(keyPrefix + key);
        return Optional.ofNullable(bucket.getAndDelete());
    }
}
