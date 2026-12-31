package com.cxl.ai.copilot.oauth;

import com.cxl.ai.copilot.core.error.AiException;
import com.cxl.ai.copilot.oauth.autoconfigure.AgentOAuthProperties;
import com.cxl.ai.copilot.oauth.security.OriginGuard;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OriginGuardTest {

    private MockHttpServletRequest request(String origin) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth/authorize/decision");
        request.setScheme("https");
        request.setServerName("app.example.com");
        request.setServerPort(443);
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        return request;
    }

    @Test
    void rejectsCrossOriginBrowserRequestsAndAllowsSameOriginOrNonBrowser() {
        AgentOAuthProperties properties = new AgentOAuthProperties();
        assertDoesNotThrow(() -> OriginGuard.verifySameOrigin(properties, request(null)));
        assertDoesNotThrow(() -> OriginGuard.verifySameOrigin(properties,
                request("https://app.example.com")));
        assertThrows(AiException.class, () -> OriginGuard.verifySameOrigin(properties,
                request("https://evil.example.com")));
        assertThrows(AiException.class, () -> OriginGuard.verifySameOrigin(properties,
                request("http://app.example.com")));

        properties.setConsentOriginCheckEnabled(false);
        assertDoesNotThrow(() -> OriginGuard.verifySameOrigin(properties,
                request("https://evil.example.com")));
    }
}
