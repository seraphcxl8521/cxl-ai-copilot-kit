package com.cxl.ai.copilot.core.support;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * 单机默认 ID 生成器：毫秒时间戳左移 20 位，低 20 位为 8 位节点号 + 12 位递增序号。
 * 多实例部署时需为每个实例配置不同的 nodeId（0-255），或替换为分布式 ID 实现。
 */
public class DefaultIdGenerator implements IdGenerator {
    private static final int NODE_BITS = 8;
    private static final int SEQUENCE_BITS = 12;
    private static final int MAX_NODE_ID = (1 << NODE_BITS) - 1;
    private static final long MAX_SEQUENCE = (1L << SEQUENCE_BITS) - 1;
    private static final int TIMESTAMP_SHIFT = NODE_BITS + SEQUENCE_BITS;
    private final AtomicLong lastId;
    private final LongSupplier clockMillis;
    private final long nodeId;

    public DefaultIdGenerator() {
        this(0, System::currentTimeMillis);
    }

    public DefaultIdGenerator(LongSupplier clockMillis) {
        this(0, clockMillis);
    }

    public DefaultIdGenerator(int nodeId, LongSupplier clockMillis) {
        if (nodeId < 0 || nodeId > MAX_NODE_ID) {
            throw new IllegalArgumentException("nodeId must be between 0 and " + MAX_NODE_ID);
        }
        this.clockMillis = clockMillis;
        this.nodeId = nodeId;
        this.lastId = new AtomicLong(-1L);
    }

    public DefaultIdGenerator(long initialId) {
        this.clockMillis = System::currentTimeMillis;
        this.nodeId = 0L;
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
            long next = (now << TIMESTAMP_SHIFT) | (nodeId << SEQUENCE_BITS) | sequence;
            if (lastId.compareAndSet(previous, next)) {
                return next;
            }
        }
    }
}
