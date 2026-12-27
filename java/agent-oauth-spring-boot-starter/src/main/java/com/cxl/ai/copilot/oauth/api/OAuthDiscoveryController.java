package com.cxl.ai.copilot.oauth.api;

import com.cxl.ai.copilot.oauth.autoconfigure.AgentOAuthProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class OAuthDiscoveryController {

    private final AgentOAuthProperties properties;

    public OAuthDiscoveryController(AgentOAuthProperties properties) {
        this.properties = properties;
    }

    @GetMapping("/.well-known/oauth-protected-resource")
    public ResponseEntity<Map<String, Object>> protectedResource(HttpServletRequest request) {
        if (!properties.isEnabled()) {
            return ResponseEntity.status(404).build();
        }
        String issuer = resolveIssuer(properties, request);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("resource", issuer + normalizeMcpPath(properties.getMcpPath()));
        body.put("authorization_servers", List.of(issuer));
        body.put("scopes_supported", properties.getAllowedScopes());
        body.put("bearer_methods_supported", List.of("header"));
        return ResponseEntity.ok(body);
    }

    @GetMapping("/.well-known/oauth-authorization-server")
    public ResponseEntity<Map<String, Object>> authorizationServer(HttpServletRequest request) {
        if (!properties.isEnabled()) {
            return ResponseEntity.status(404).build();
        }
        String issuer = resolveIssuer(properties, request);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("issuer", issuer);
        body.put("authorization_endpoint", issuer + "/oauth/authorize");
        body.put("token_endpoint", issuer + "/oauth/token");
        body.put("revocation_endpoint", issuer + "/oauth/revoke");
        if (properties.isDcrEnabled()) {
            body.put("registration_endpoint", issuer + "/oauth/register");
        }
        body.put("response_types_supported", List.of("code"));
        body.put("grant_types_supported", List.of("authorization_code", "refresh_token"));
        body.put("code_challenge_methods_supported", List.of("S256"));
        body.put("scopes_supported", properties.getAllowedScopes());
        body.put("token_endpoint_auth_methods_supported", List.of("none"));
        return ResponseEntity.ok(body);
    }

    public static String resolveIssuer(AgentOAuthProperties properties, HttpServletRequest request) {
        return resolveIssuer(properties, request.getScheme(), request.getServerName(), request.getServerPort());
    }

    private static String normalizeMcpPath(String path) {
        if (path == null || path.isBlank()) {
            return "/mcp";
        }
        String trimmed = path.trim();
        return trimmed.startsWith("/") ? trimmed : "/" + trimmed;
    }

    public static String resolveIssuer(AgentOAuthProperties properties, String scheme, String host, int port) {
        String configured = properties.getIssuer();
        if (configured != null && !configured.isBlank()) {
            String trimmed = configured.trim();
            while (trimmed.endsWith("/")) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            if (!trimmed.isBlank()) {
                return trimmed;
            }
        }
        boolean defaultPort = ("http".equalsIgnoreCase(scheme) && port == 80)
                || ("https".equalsIgnoreCase(scheme) && port == 443);
        return defaultPort ? scheme + "://" + host : scheme + "://" + host + ":" + port;
    }
}
