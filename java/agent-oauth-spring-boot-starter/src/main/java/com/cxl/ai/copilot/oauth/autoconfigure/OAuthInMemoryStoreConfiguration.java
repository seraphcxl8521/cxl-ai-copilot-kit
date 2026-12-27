package com.cxl.ai.copilot.oauth.autoconfigure;

import com.cxl.ai.copilot.oauth.store.InMemoryOAuthClientStore;
import com.cxl.ai.copilot.oauth.store.InMemoryOAuthGrantStore;
import com.cxl.ai.copilot.oauth.store.OAuthClientStore;
import com.cxl.ai.copilot.oauth.store.OAuthGrantStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class OAuthInMemoryStoreConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public OAuthClientStore oauthClientStore() {
        return new InMemoryOAuthClientStore();
    }

    @Bean
    @ConditionalOnMissingBean
    public OAuthGrantStore oauthGrantStore() {
        return new InMemoryOAuthGrantStore();
    }
}
