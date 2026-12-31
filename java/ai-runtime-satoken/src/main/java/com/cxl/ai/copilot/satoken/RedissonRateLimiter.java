package com.cxl.ai.copilot.satoken;

import com.cxl.ai.copilot.core.security.AiRateLimiter;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;

import java.util.List;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * 基于 Redisson Lua 脚本的滑动窗口限流器：清理、计数与写入在 Redis 端原子执行。
 */
public class RedissonRateLimiter implements AiRateLimiter {

    private static final String SLIDING_WINDOW_SCRIPT = """
            local key = KEYS[1]
            local now = tonumber(ARGV[1])
            local window = tonumber(ARGV[2])
            local limit = tonumber(ARGV[3])
            local member = ARGV[4]
            redis.call('ZREMRANGEBYSCORE', key, '-inf', now - window)
            local count = redis.call('ZCARD', key)
            if limit <= 0 or count >= limit then
              local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')
              local retry = 1
              if oldest[2] then
                local retryMillis = window - (now - tonumber(oldest[2]))
                if retryMillis < 1 then retryMillis = 1 end
                retry = math.ceil(retryMillis / 1000)
                if retry < 1 then retry = 1 end
              end
              return '0:' .. tostring(retry)
            end
            redis.call('ZADD', key, now, member)
            local expire = window * 2
            if expire < 60000 then expire = 60000 end
            redis.call('PEXPIRE', key, expire)
            return '1:' .. tostring(limit - count - 1)
            """;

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
        String result = redissonClient.getScript(StringCodec.INSTANCE).eval(
                RScript.Mode.READ_WRITE,
                SLIDING_WINDOW_SCRIPT,
                RScript.ReturnType.VALUE,
                List.of(keyPrefix + key),
                String.valueOf(now),
                String.valueOf(windowMillis),
                String.valueOf(effectiveLimit),
                UUID.randomUUID().toString());
        return parseDecision(result);
    }

    private static Decision parseDecision(String result) {
        if (result == null) {
            return Decision.deny(1);
        }
        int separator = result.indexOf(':');
        if (separator < 0) {
            return Decision.deny(1);
        }
        boolean allowed = "1".equals(result.substring(0, separator));
        long value;
        try {
            value = Long.parseLong(result.substring(separator + 1));
        } catch (NumberFormatException ex) {
            value = 1;
        }
        return allowed ? Decision.allow(Math.max(0, value)) : Decision.deny(Math.max(1, value));
    }
}
