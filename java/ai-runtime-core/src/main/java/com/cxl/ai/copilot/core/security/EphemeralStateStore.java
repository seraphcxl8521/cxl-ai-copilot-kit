package com.cxl.ai.copilot.core.security;

import java.time.Duration;
import java.util.Optional;

public interface EphemeralStateStore {
    void put(String key, String value, Duration ttl);

    Optional<String> consume(String key);
}
