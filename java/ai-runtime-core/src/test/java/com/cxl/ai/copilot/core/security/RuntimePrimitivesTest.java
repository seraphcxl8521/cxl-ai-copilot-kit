package com.cxl.ai.copilot.core.security;

import com.cxl.ai.copilot.core.support.DefaultIdGenerator;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimePrimitivesTest {

    @Test
    void inMemoryRateLimiterUsesSlidingWindow() {
        AtomicLong clock = new AtomicLong(1_000L);
        InMemoryRateLimiter limiter = new InMemoryRateLimiter(clock::get);
        assertTrue(limiter.tryAcquire("u1", 2, 60).allowed());
        assertTrue(limiter.tryAcquire("u1", 2, 60).allowed());
        AiRateLimiter.Decision denied = limiter.tryAcquire("u1", 2, 60);
        assertFalse(denied.allowed());
        assertTrue(denied.retryAfterSeconds() >= 1);
        assertTrue(limiter.tryAcquire("u2", 2, 60).allowed());

        clock.addAndGet(60_000L);
        assertTrue(limiter.tryAcquire("u1", 2, 60).allowed());
    }

    @Test
    void inMemoryEphemeralStateStoreConsumesOnceAndRespectsTtl() {
        AtomicLong clock = new AtomicLong(5_000L);
        InMemoryEphemeralStateStore store = new InMemoryEphemeralStateStore(clock::get);
        store.put("code", "value", Duration.ofSeconds(30));
        assertEquals(Optional.of("value"), store.consume("code"));
        assertEquals(Optional.empty(), store.consume("code"));

        store.put("expired", "value", Duration.ofSeconds(1));
        clock.addAndGet(1_000L);
        assertEquals(Optional.empty(), store.consume("expired"));
    }

    @Test
    void defaultIdGeneratorIsMonotonic() {
        DefaultIdGenerator generator = new DefaultIdGenerator();
        long first = generator.nextId();
        long second = generator.nextId();
        assertTrue(second > first);
    }

    @Test
    void defaultIdGeneratorUsesSequenceBitsWithinSameMillisecond() {
        AtomicLong clock = new AtomicLong(1_700_000_000_000L);
        DefaultIdGenerator generator = new DefaultIdGenerator(clock::get);
        long first = generator.nextId();
        long second = generator.nextId();
        assertEquals(first >>> 20, second >>> 20);
        assertEquals((first & ((1L << 20) - 1)) + 1, second & ((1L << 20) - 1));
        clock.addAndGet(1L);
        long nextMillis = generator.nextId();
        assertEquals((first >>> 20) + 1, nextMillis >>> 20);
        assertEquals(0L, nextMillis & ((1L << 20) - 1));
    }
}
