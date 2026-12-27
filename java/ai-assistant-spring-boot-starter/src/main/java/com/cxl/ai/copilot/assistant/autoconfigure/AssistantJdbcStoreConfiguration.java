package com.cxl.ai.copilot.assistant.autoconfigure;

import com.cxl.ai.copilot.assistant.store.AssistantMessageStore;
import com.cxl.ai.copilot.assistant.store.AssistantSessionStore;
import com.cxl.ai.copilot.assistant.store.JdbcAssistantMessageStore;
import com.cxl.ai.copilot.assistant.store.JdbcAssistantSessionStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(name = "org.springframework.jdbc.core.simple.JdbcClient")
@ConditionalOnBean(type = "org.springframework.jdbc.core.simple.JdbcClient")
public class AssistantJdbcStoreConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public AssistantMessageStore assistantMessageStore(JdbcClient jdbcClient) {
        return new JdbcAssistantMessageStore(jdbcClient);
    }

    @Bean
    @ConditionalOnMissingBean
    public AssistantSessionStore assistantSessionStore(JdbcClient jdbcClient) {
        return new JdbcAssistantSessionStore(jdbcClient);
    }
}
