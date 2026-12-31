package com.cxl.ai.copilot.oauth;

import com.cxl.ai.copilot.core.error.AiException;
import com.cxl.ai.copilot.core.security.InMemoryRateLimiter;
import com.cxl.ai.copilot.core.support.DefaultIdGenerator;
import com.cxl.ai.copilot.oauth.api.OAuthDiscoveryController;
import com.cxl.ai.copilot.oauth.api.OAuthDcrController;
import com.cxl.ai.copilot.oauth.autoconfigure.AgentOAuthProperties;
import com.cxl.ai.copilot.oauth.model.OAuthClient;
import com.cxl.ai.copilot.oauth.model.OAuthModels;
import com.cxl.ai.copilot.oauth.service.OAuthDcrService;
import com.cxl.ai.copilot.oauth.store.InMemoryOAuthClientStore;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OAuthDiscoveryAndDcrTest {

    private AgentOAuthProperties props() {
        AgentOAuthProperties properties = new AgentOAuthProperties();
        properties.setIssuer("https://api.example.com");
        properties.setDcrEnabled(true);
        properties.setAllowedRedirectHosts(List.of("agent.example.com"));
        properties.setAllowedScopes(List.of("agent:read"));
        return properties;
    }

    @Test
    void discoveryEndpointsExposeConfiguredIssuerAndRfcFields() {
        AgentOAuthProperties properties = props();
        OAuthDiscoveryController controller = new OAuthDiscoveryController(properties);
        MockHttpServletRequest request = new MockHttpServletRequest();

        ResponseEntity<Map<String, Object>> resource = controller.protectedResource(request);
        assertEquals(HttpStatus.OK, resource.getStatusCode());
        assertEquals("https://api.example.com/mcp", resource.getBody().get("resource"));
        assertEquals(List.of("https://api.example.com"), resource.getBody().get("authorization_servers"));
        assertEquals(List.of("agent:read"), resource.getBody().get("scopes_supported"));
        assertEquals(List.of("header"), resource.getBody().get("bearer_methods_supported"));

        ResponseEntity<Map<String, Object>> server = controller.authorizationServer(request);
        assertEquals(HttpStatus.OK, server.getStatusCode());
        assertEquals("https://api.example.com", server.getBody().get("issuer"));
        assertEquals("https://api.example.com/oauth/authorize", server.getBody().get("authorization_endpoint"));
        assertEquals("https://api.example.com/oauth/token", server.getBody().get("token_endpoint"));
        assertEquals("https://api.example.com/oauth/revoke", server.getBody().get("revocation_endpoint"));
        assertEquals("https://api.example.com/oauth/register", server.getBody().get("registration_endpoint"));
        assertEquals(List.of("code"), server.getBody().get("response_types_supported"));
        assertEquals(List.of("authorization_code", "refresh_token"), server.getBody().get("grant_types_supported"));
        assertEquals(List.of("S256"), server.getBody().get("code_challenge_methods_supported"));
        assertEquals(List.of("none"), server.getBody().get("token_endpoint_auth_methods_supported"));
    }

    @Test
    void discoveryDerivesIssuerFromRequestAndOmitsRegistrationWhenDcrDisabled() {
        AgentOAuthProperties properties = props();
        properties.setIssuer(" ");
        properties.setDcrEnabled(false);
        OAuthDiscoveryController controller = new OAuthDiscoveryController(properties);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setScheme("https");
        request.setServerName("mcp.local");
        request.setServerPort(8443);

        Map<String, Object> resource = controller.protectedResource(request).getBody();
        assertEquals("https://mcp.local:8443/mcp", resource.get("resource"));
        assertEquals(List.of("https://mcp.local:8443"), resource.get("authorization_servers"));

        Map<String, Object> server = controller.authorizationServer(request).getBody();
        assertEquals("https://mcp.local:8443", server.get("issuer"));
        assertTrue(!server.containsKey("registration_endpoint"));

        assertEquals("https://mcp.local:8443",
                OAuthDiscoveryController.resolveIssuer(properties, "https", "mcp.local", 8443));
    }

    @Test
    void discoveryReturnsNotFoundWhenDisabled() {
        AgentOAuthProperties properties = props();
        properties.setEnabled(false);
        OAuthDiscoveryController controller = new OAuthDiscoveryController(properties);
        MockHttpServletRequest request = new MockHttpServletRequest();
        assertEquals(HttpStatus.NOT_FOUND, controller.protectedResource(request).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, controller.authorizationServer(request).getStatusCode());
    }

    @Test
    void dcrAcceptsLocalhostLoopbackAndWhitelistedHostWithSnakeAndCamelCase() {
        AgentOAuthProperties properties = props();
        InMemoryOAuthClientStore store = new InMemoryOAuthClientStore();
        OAuthDcrService service = new OAuthDcrService(properties, store, new DefaultIdGenerator());
        OAuthDcrController controller = new OAuthDcrController(service, properties, new InMemoryRateLimiter());

        Map<String, Object> body = Map.of(
                "client_name", "Cursor",
                "redirect_uris", List.of("http://localhost:3000/callback", "http://127.0.0.1:8081/callback",
                        "https://agent.example.com/oauth/cb"),
                "scope", "agent:read");
        ResponseEntity<Map<String, Object>> response = controller.register(body, new MockHttpServletRequest());
        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals("Cursor", response.getBody().get("client_name"));
        assertEquals(List.of("authorization_code", "refresh_token"), response.getBody().get("grant_types"));
        assertEquals(List.of("code"), response.getBody().get("response_types"));
        assertEquals("none", response.getBody().get("token_endpoint_auth_method"));
        assertEquals("agent:read", response.getBody().get("scope"));
        String clientId = String.valueOf(response.getBody().get("client_id"));
        assertTrue(clientId.startsWith("dcr_"));
        OAuthClient saved = store.findByClientId(clientId).orElseThrow();
        assertTrue(saved.dcrRegistered());
        assertEquals("ACTIVE", saved.status());
        assertEquals(List.of("agent:read"), saved.allowedScopes());

        ResponseEntity<Map<String, Object>> camel = controller.register(Map.of(
                "clientName", "Claude Desktop",
                "redirectUris", List.of("http://localhost:6274/oauth/callback"),
                "scope", "agent:read"), new MockHttpServletRequest());
        assertEquals(HttpStatus.CREATED, camel.getStatusCode());
        assertEquals("Claude Desktop", camel.getBody().get("client_name"));
    }

    @Test
    void dcrRejectsExternalRedirectUriEmptyRedirectsAndUnsupportedScope() {
        AgentOAuthProperties properties = props();
        InMemoryOAuthClientStore store = new InMemoryOAuthClientStore();
        OAuthDcrService service = new OAuthDcrService(properties, store, new DefaultIdGenerator());
        OAuthDcrController controller = new OAuthDcrController(service, properties, new InMemoryRateLimiter());

        for (String redirectUri : List.of("http://evil.example.com/callback",
                "https://evil.example.com/callback", "https://agent.example.com.evil.com/cb",
                "javascript:alert(1)", "not-a-uri")) {
            ResponseEntity<Map<String, Object>> response = controller.register(Map.of(
                    "client_name", "Bad Client", "redirect_uris", List.of(redirectUri)),
                    new MockHttpServletRequest());
            assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
            assertEquals("invalid_redirect_uri", response.getBody().get("error"));
        }
        assertThrows(OAuthDcrService.DcrException.class, () -> service.register(new OAuthModels.DcrRequest(
                "No Redirect", List.of(), null, null, null, null)));
        OAuthDcrService.DcrException scopeError = assertThrows(OAuthDcrService.DcrException.class,
                () -> service.register(new OAuthModels.DcrRequest("Bad Scope",
                        List.of("http://localhost:3000/cb"), null, null, null, "agent:read agent:write")));
        assertEquals("invalid_scope", scopeError.error());
    }

    @Test
    void dcrReturnsForbiddenWhenDisabledAndRateLimitsByIp() {
        AgentOAuthProperties properties = props();
        properties.setDcrRateLimitPerMinute(2);
        properties.setDcrRateLimitWindowSeconds(60);
        InMemoryOAuthClientStore store = new InMemoryOAuthClientStore();
        OAuthDcrService service = new OAuthDcrService(properties, store, new DefaultIdGenerator());
        OAuthDcrController controller = new OAuthDcrController(service, properties, new InMemoryRateLimiter());
        Map<String, Object> body = Map.of("client_name", "Rate Limited",
                "redirect_uris", List.of("http://127.0.0.1:43210/callback"));

        assertEquals(HttpStatus.CREATED, controller.register(body, requestFrom("203.0.113.10")).getStatusCode());
        assertEquals(HttpStatus.CREATED, controller.register(body, requestFrom("203.0.113.10")).getStatusCode());
        ResponseEntity<Map<String, Object>> limited = controller.register(body, requestFrom("203.0.113.10"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, limited.getStatusCode());
        assertNotNull(limited.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
        assertEquals("rate_limited", limited.getBody().get("error"));
        assertEquals(HttpStatus.CREATED, controller.register(body, requestFrom("203.0.113.11")).getStatusCode());

        properties.setDcrEnabled(false);
        assertEquals(HttpStatus.FORBIDDEN, controller.register(body, requestFrom("203.0.113.12")).getStatusCode());
        assertThrows(AiException.class, () -> service.register(new OAuthModels.DcrRequest(
                "Disabled", List.of("http://localhost:3000/cb"), null, null, null, null)));
    }

    @Test
    void dcrIgnoresForwardedHeaderUnlessExplicitlyTrusted() {
        AgentOAuthProperties properties = props();
        properties.setDcrRateLimitPerMinute(1);
        properties.setDcrRateLimitWindowSeconds(60);
        InMemoryOAuthClientStore store = new InMemoryOAuthClientStore();
        OAuthDcrService service = new OAuthDcrService(properties, store, new DefaultIdGenerator());
        OAuthDcrController controller = new OAuthDcrController(service, properties, new InMemoryRateLimiter());
        Map<String, Object> body = Map.of("client_name", "Forwarded",
                "redirect_uris", List.of("http://127.0.0.1:43211/callback"));

        MockHttpServletRequest first = requestFrom("10.0.0.1");
        first.addHeader("X-Forwarded-For", "203.0.113.99");
        assertEquals(HttpStatus.CREATED, controller.register(body, first).getStatusCode());
        MockHttpServletRequest second = requestFrom("10.0.0.2");
        second.addHeader("X-Forwarded-For", "203.0.113.99");
        assertEquals(HttpStatus.CREATED, controller.register(body, second).getStatusCode());

        properties.setTrustForwardedHeaders(true);
        OAuthDcrController trusting = new OAuthDcrController(service, properties, new InMemoryRateLimiter());
        MockHttpServletRequest third = requestFrom("10.0.0.3");
        third.addHeader("X-Forwarded-For", "198.51.100.7");
        assertEquals(HttpStatus.CREATED, trusting.register(body, third).getStatusCode());
        MockHttpServletRequest fourth = requestFrom("10.0.0.4");
        fourth.addHeader("X-Forwarded-For", "198.51.100.7");
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, trusting.register(body, fourth).getStatusCode());
    }

    private MockHttpServletRequest requestFrom(String ip) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(ip);
        return request;
    }
}
