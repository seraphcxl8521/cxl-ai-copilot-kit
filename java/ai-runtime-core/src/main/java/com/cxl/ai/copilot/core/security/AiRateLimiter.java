package com.cxl.ai.copilot.core.security;

public interface AiRateLimiter {
    record Decision(boolean allowed, long remaining, long retryAfterSeconds) {
        public static Decision allow(long remaining) {
            return new Decision(true, remaining, 0);
        }

        public static Decision deny(long retryAfterSeconds) {
            return new Decision(false, 0, Math.max(1, retryAfterSeconds));
        }
    }

    Decision tryAcquire(String key, int limit, int windowSeconds);
}
