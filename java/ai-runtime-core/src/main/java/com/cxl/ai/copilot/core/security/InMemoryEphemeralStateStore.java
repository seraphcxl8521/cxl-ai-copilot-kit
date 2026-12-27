package com.cxl.ai.copilot.core.security;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

public class InMemoryEphemeralStateStore implements EphemeralStateStore {

    private record Entry(String value, long expiresAtMillis) {
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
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
        long ttlMillis = ttl == null ? 0L : Math.max(0L, ttl.toMillis());
        entries.put(key, new Entry(value, clockMillis.getAsLong() + ttlMillis));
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
}
