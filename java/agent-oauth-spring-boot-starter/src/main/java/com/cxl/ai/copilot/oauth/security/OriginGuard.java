package com.cxl.ai.copilot.oauth.security;

import com.cxl.ai.copilot.core.error.AiException;
import com.cxl.ai.copilot.oauth.autoconfigure.AgentOAuthProperties;
import jakarta.servlet.http.HttpServletRequest;

import java.net.URI;

/**
 * 同源校验：浏览器发起的跨站请求会携带 Origin/Referer，与当前请求主机不一致时拒绝。
 * 无 Origin/Referer 的非浏览器请求（服务端、命令行客户端）放行。
 */
public final class OriginGuard {

    private OriginGuard() {
    }

    public static void verifySameOrigin(AgentOAuthProperties properties, HttpServletRequest request) {
        if (!properties.isConsentOriginCheckEnabled() || request == null) {
            return;
        }
        String source = request.getHeader("Origin");
        if (source == null || source.isBlank()) {
            source = request.getHeader("Referer");
        }
        if (source == null || source.isBlank()) {
            return;
        }
        try {
            URI uri = URI.create(source);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null
                    || !scheme.equalsIgnoreCase(request.getScheme())
                    || !host.equalsIgnoreCase(request.getServerName())) {
                throw new IllegalArgumentException("origin mismatch");
            }
            int sourcePort = uri.getPort() >= 0 ? uri.getPort() : defaultPort(scheme);
            int requestPort = request.getServerPort() > 0
                    ? request.getServerPort() : defaultPort(request.getScheme());
            if (sourcePort != requestPort) {
                throw new IllegalArgumentException("port mismatch");
            }
        } catch (RuntimeException ex) {
            throw AiException.forbidden("Cross-origin request is not allowed");
        }
    }

    private static int defaultPort(String scheme) {
        return "https".equalsIgnoreCase(scheme) ? 443 : 80;
    }
}
