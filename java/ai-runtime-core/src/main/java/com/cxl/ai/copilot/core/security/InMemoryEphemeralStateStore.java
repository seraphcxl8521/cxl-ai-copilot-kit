package com.cxl.ai.copilot.core.security;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

public class InMemoryEphemeralStateStore implements EphemeralStateStore {

    private static final int CLEANUP_INTERVAL = 256;

    private record Entry(String value, long expiresAtMillis) {
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final AtomicLong writes = new AtomicLong();
    private final LongSupplier clockMillis;

    public InMemoryEphemeralStateStore() {
        this(System::currentTimeMillis);
    }

    public InMemoryEphemeralStateStore(LongSupplier clockMillis) {
        this.clockMillis = clockMillis;
    }

    @Override
    public void put(String key, String value, Duration ttl) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("State key must not be blank");
        }
        long now = clockMillis.getAsLong();
        long ttlMillis = ttl == null ? 0L : Math.max(0L, ttl.toMillis());
        entries.put(key, new Entry(value, now + ttlMillis));
        if ((writes.incrementAndGet() & (CLEANUP_INTERVAL - 1)) == 0) {
            purgeExpired(now);
        }
    }

    @Override
    public Optional<String> consume(String key) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        Entry entry = entries.remove(key);
        if (entry == null || entry.expiresAtMillis() <= clockMillis.getAsLong()) {
            return Optional.empty();
        }
        return Optional.of(entry.value());
    }

    private void purgeExpired(long now) {
        entries.forEach((key, entry) -> {
            if (entry.expiresAtMillis() <= now) {
                entries.remove(key, entry);
            }
        });
    }
}
