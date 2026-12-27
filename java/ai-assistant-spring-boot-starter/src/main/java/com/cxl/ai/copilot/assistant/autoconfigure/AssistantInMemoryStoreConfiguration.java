package com.cxl.ai.copilot.assistant.autoconfigure;

import com.cxl.ai.copilot.assistant.store.AssistantMessageStore;
import com.cxl.ai.copilot.assistant.store.AssistantSessionStore;
import com.cxl.ai.copilot.assistant.store.InMemoryAssistantMessageStore;
import com.cxl.ai.copilot.assistant.store.InMemoryAssistantSessionStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class AssistantInMemoryStoreConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public AssistantMessageStore assistantMessageStore() {
        return new InMemoryAssistantMessageStore();
    }

    @Bean
    @ConditionalOnMissingBean
    public AssistantSessionStore assistantSessionStore(AssistantMessageStore messageStore) {
        return new InMemoryAssistantSessionStore(messageStore);
    }
}
