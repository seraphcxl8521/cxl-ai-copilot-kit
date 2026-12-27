package com.cxl.ai.copilot.oauth.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.oauth.store.JdbcOAuthClientStore;
import com.cxl.ai.copilot.oauth.store.JdbcOAuthGrantStore;
import com.cxl.ai.copilot.oauth.store.OAuthClientStore;
import com.cxl.ai.copilot.oauth.store.OAuthGrantStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(name = "org.springframework.jdbc.core.simple.JdbcClient")
@ConditionalOnBean(type = "org.springframework.jdbc.core.simple.JdbcClient")
public class OAuthJdbcStoreConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public OAuthClientStore oauthClientStore(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        return new JdbcOAuthClientStore(jdbcClient, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public OAuthGrantStore oauthGrantStore(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        return new JdbcOAuthGrantStore(jdbcClient, objectMapper);
    }
}
