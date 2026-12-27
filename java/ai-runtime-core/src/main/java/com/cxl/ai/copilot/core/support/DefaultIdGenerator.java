package com.cxl.ai.copilot.core.support;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * 单机默认 ID 生成器：毫秒时间戳左移 20 位并附加递增序号。
 */
public class DefaultIdGenerator implements IdGenerator {
    private static final int SEQUENCE_BITS = 20;
    private static final long MAX_SEQUENCE = (1L << SEQUENCE_BITS) - 1;
    private static final long TIMESTAMP_SHIFT = SEQUENCE_BITS;
    private final AtomicLong lastId;
    private final LongSupplier clockMillis;

    public DefaultIdGenerator() {
        this(System::currentTimeMillis);
    }

    public DefaultIdGenerator(LongSupplier clockMillis) {
        this.clockMillis = clockMillis;
        this.lastId = new AtomicLong(-1L);
    }

    public DefaultIdGenerator(long initialId) {
        this.clockMillis = System::currentTimeMillis;
        this.lastId = new AtomicLong(initialId);
    }

    @Override
    public long nextId() {
        while (true) {
            long previous = lastId.get();
            long now = clockMillis.getAsLong();
            long previousTimestamp = previous < 0 ? -1L : previous >>> TIMESTAMP_SHIFT;
            long sequence;
            if (now > previousTimestamp) {
                sequence = 0L;
            } else {
                if (now < previousTimestamp) {
                    now = previousTimestamp;
                }
                sequence = (previous & MAX_SEQUENCE) + 1L;
                if (sequence > MAX_SEQUENCE) {
                    now = previousTimestamp + 1L;
                    sequence = 0L;
                }
            }
            long next = (now << TIMESTAMP_SHIFT) | sequence;
            if (lastId.compareAndSet(previous, next)) {
                return next;
            }
        }
    }
}
