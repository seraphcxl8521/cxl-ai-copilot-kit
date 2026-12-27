package com.cxl.ai.copilot.mcp.security;

import com.cxl.ai.copilot.core.principal.PrincipalContext;

import java.util.Optional;

/**
 * 外部 Agent 令牌校验 SPI：可由 agent-oauth-spring-boot-starter 默认实现，或由宿主替换为外部 IdP JWKS 校验器。
 */
@FunctionalInterface
public interface AgentTokenAuthenticator {
    record AuthenticatedAgent(PrincipalContext principal, String clientId, String grantId) {}

    Optional<AuthenticatedAgent> authenticate(String bearerToken);
}
