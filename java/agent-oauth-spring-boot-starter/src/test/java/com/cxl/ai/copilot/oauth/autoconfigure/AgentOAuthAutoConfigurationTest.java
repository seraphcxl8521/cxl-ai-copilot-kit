package com.cxl.ai.copilot.oauth.autoconfigure;

import com.cxl.ai.copilot.mcp.autoconfigure.AgentMcpAutoConfiguration;
import com.cxl.ai.copilot.mcp.security.AgentTokenAuthenticator;
import com.cxl.ai.copilot.oauth.security.DefaultAgentTokenAuthenticator;
import com.cxl.ai.copilot.oauth.store.InMemoryOAuthClientStore;
import com.cxl.ai.copilot.oauth.store.InMemoryOAuthGrantStore;
import com.cxl.ai.copilot.oauth.store.OAuthClientStore;
import com.cxl.ai.copilot.oauth.store.OAuthGrantStore;
import com.cxl.ai.copilot.runtime.autoconfigure.AiRuntimeAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class AgentOAuthAutoConfigurationTest {

    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AiRuntimeAutoConfiguration.class, AgentOAuthAutoConfiguration.class))
                .withPropertyValues("cxl.ai.oauth.jwt-secret=" + JWT_SECRET);
    }

    @Test
    void assemblesInMemoryStoresWhenNoJdbcClientBeanIsPresent() {
        runner().run(context -> {
            assertNull(context.getStartupFailure(), String.valueOf(context.getStartupFailure()));
            assertNotNull(context.getBean(OAuthClientStore.class));
            assertNotNull(context.getBean(OAuthGrantStore.class));
            assertInstanceOf(InMemoryOAuthClientStore.class, context.getBean(OAuthClientStore.class));
            assertInstanceOf(InMemoryOAuthGrantStore.class, context.getBean(OAuthGrantStore.class));
        });
    }

    @Test
    void oauthDefaultAuthenticatorWinsOverMcpFallbackWhenBothAutoConfigurationsLoad() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        AiRuntimeAutoConfiguration.class, AgentOAuthAutoConfiguration.class,
                        AgentMcpAutoConfiguration.class))
                .withPropertyValues("cxl.ai.oauth.jwt-secret=" + JWT_SECRET)
                .run(context -> {
                    assertNull(context.getStartupFailure(), String.valueOf(context.getStartupFailure()));
                    assertInstanceOf(DefaultAgentTokenAuthenticator.class,
                            context.getBean(AgentTokenAuthenticator.class));
                });
    }
}
