package com.cxl.ai.copilot.core.principal;

import java.util.Optional;

/**
 * 宿主项目实现该 SPI，将自身认证上下文（JWT / Sa-Token / Spring Security）桥接为 PrincipalContext。
 */
@FunctionalInterface
public interface PrincipalResolver {
    Optional<PrincipalContext> resolveCurrent();

    default PrincipalContext requireCurrent() {
        return resolveCurrent().orElseThrow(() -> new IllegalStateException("Unauthenticated principal"));
    }
}
