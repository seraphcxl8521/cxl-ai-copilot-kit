package com.cxl.ai.satoken;

import com.cxl.ai.core.security.EphemeralStateStore;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;

import java.time.Duration;
import java.util.Optional;

public class RedissonEphemeralStateStore implements EphemeralStateStore {
    private final RedissonClient redissonClient;
    private final String keyPrefix;

    public RedissonEphemeralStateStore(RedissonClient redissonClient, String keyPrefix) {
        this.redissonClient = redissonClient;
        this.keyPrefix = keyPrefix == null ? "cxl:ai:state:" : keyPrefix;
    }

    @Override
    public void put(String key, String value, Duration ttl) {
        RBucket<String> bucket = redissonClient.getBucket(keyPrefix + key);
        bucket.set(value, ttl);
    }

    @Override
    public Optional<String> consume(String key) {
        RBucket<String> bucket = redissonClient.getBucket(keyPrefix + key);
        return Optional.ofNullable(bucket.getAndDelete());
    }
}
