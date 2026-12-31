package com.cxl.ai.copilot.core.security;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * 单机滑动窗口限流器：按 key 维护窗口内请求时间戳，并周期性清理过期 key。
 */
public class InMemoryRateLimiter implements AiRateLimiter {

    private static final int CLEANUP_INTERVAL = 1024;
    private static final long IDLE_GRACE_MILLIS = 60_000L;

    private final Map<String, WindowState> windows = new ConcurrentHashMap<>();
    private final AtomicLong operations = new AtomicLong();
    private final LongSupplier clockMillis;

    public InMemoryRateLimiter() {
        this(System::currentTimeMillis);
    }

    public InMemoryRateLimiter(LongSupplier clockMillis) {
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
        WindowState state = windows.computeIfAbsent(key, ignored -> new WindowState());
        Decision decision;
        synchronized (state) {
            state.lastAccessMillis = now;
            state.windowMillis = Math.max(state.windowMillis, windowMillis);
            while (!state.timestamps.isEmpty() && state.timestamps.peekFirst() <= now - windowMillis) {
                state.timestamps.pollFirst();
            }
            if (effectiveLimit == 0 || state.timestamps.size() >= effectiveLimit) {
                long oldest = state.timestamps.isEmpty() ? now : state.timestamps.peekFirst();
                long retryMillis = Math.max(1L, windowMillis - (now - oldest));
                long retrySeconds = Math.max(1L, (retryMillis + 999L) / 1000L);
                decision = Decision.deny(retrySeconds);
            } else {
                state.timestamps.addLast(now);
                decision = Decision.allow(Math.max(0, effectiveLimit - state.timestamps.size()));
            }
        }
        if ((operations.incrementAndGet() & (CLEANUP_INTERVAL - 1)) == 0) {
            purgeStale(now);
        }
        return decision;
    }

    private void purgeStale(long now) {
        windows.forEach((key, state) -> {
            synchronized (state) {
                if (now - state.lastAccessMillis > state.windowMillis + IDLE_GRACE_MILLIS) {
                    windows.remove(key, state);
                }
            }
        });
    }

    private static final class WindowState {
        private final Deque<Long> timestamps = new ArrayDeque<>();
        private long lastAccessMillis;
        private long windowMillis;
    }
}
