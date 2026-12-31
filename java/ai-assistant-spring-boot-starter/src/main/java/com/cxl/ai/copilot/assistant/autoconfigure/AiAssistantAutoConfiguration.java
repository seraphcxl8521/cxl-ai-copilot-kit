package com.cxl.ai.copilot.assistant.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.assistant.api.AssistantController;
import com.cxl.ai.copilot.assistant.api.AssistantExceptionHandler;
import com.cxl.ai.copilot.assistant.application.AssistantChatService;
import com.cxl.ai.copilot.assistant.knowledge.KnowledgeBundleLoader;
import com.cxl.ai.copilot.assistant.knowledge.KnowledgeSearchService;
import com.cxl.ai.copilot.assistant.prompt.DefaultPromptTemplateProvider;
import com.cxl.ai.copilot.assistant.prompt.PromptTemplateProvider;
import com.cxl.ai.copilot.assistant.prompt.SuggestionProvider;
import com.cxl.ai.copilot.assistant.store.AssistantMessageStore;
import com.cxl.ai.copilot.assistant.store.AssistantSessionStore;
import com.cxl.ai.copilot.core.llm.OpenAiCompatClient;
import com.cxl.ai.copilot.core.principal.PrincipalResolver;
import com.cxl.ai.copilot.core.security.AiRateLimiter;
import com.cxl.ai.copilot.core.security.PiiSanitizer;
import com.cxl.ai.copilot.core.support.IdGenerator;
import com.cxl.ai.copilot.core.tool.AiToolRegistry;
import com.cxl.ai.copilot.runtime.autoconfigure.AiRuntimeAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@AutoConfiguration(after = AiRuntimeAutoConfiguration.class, afterName = {
        "org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration",
        "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration",
        "org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration",
        "org.springframework.boot.autoconfigure.jdbc.JdbcClientAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration",
        "org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration"
})
@Import({AssistantJdbcStoreConfiguration.class, AssistantInMemoryStoreConfiguration.class})
@EnableScheduling
@EnableConfigurationProperties(AiAssistantProperties.class)
@ConditionalOnProperty(prefix = "cxl.ai.assistant", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AiAssistantAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public OpenAiCompatClient openAiCompatClient(AiAssistantProperties properties, ObjectMapper objectMapper) {
        return new OpenAiCompatClient(properties.toOpenAiConfig(), objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public KnowledgeBundleLoader knowledgeBundleLoader(ObjectMapper objectMapper, AiAssistantProperties properties) {
        KnowledgeBundleLoader loader = new KnowledgeBundleLoader(objectMapper, properties);
        if (properties.isFailFast()) {
            loader.load();
        }
        return loader;
    }

    @Bean
    @ConditionalOnMissingBean
    public KnowledgeSearchService knowledgeSearchService(KnowledgeBundleLoader loader) {
        return new KnowledgeSearchService(loader);
    }

    @Bean
    @ConditionalOnMissingBean
    public PromptTemplateProvider promptTemplateProvider(AiAssistantProperties properties) {
        return new DefaultPromptTemplateProvider(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public SuggestionProvider suggestionProvider() {
        return new SuggestionProvider.Default();
    }

    @Bean
    @ConditionalOnMissingBean
    public AssistantChatService assistantChatService(AiAssistantProperties properties,
                                                     AssistantSessionStore sessionStore,
                                                     AssistantMessageStore messageStore,
                                                     KnowledgeSearchService searchService,
                                                     PromptTemplateProvider promptProvider,
                                                     SuggestionProvider suggestionProvider,
                                                     OpenAiCompatClient llmClient,
                                                     AiRateLimiter rateLimiter,
                                                     PiiSanitizer piiSanitizer,
                                                     AiToolRegistry toolRegistry,
                                                     IdGenerator idGenerator,
                                                     ObjectMapper objectMapper) {
        return new AssistantChatService(properties, sessionStore, messageStore, searchService,
                promptProvider, suggestionProvider, llmClient, rateLimiter, piiSanitizer,
                toolRegistry, idGenerator, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public AssistantController assistantController(AssistantChatService chatService,
                                                   PrincipalResolver principalResolver) {
        return new AssistantController(chatService, principalResolver);
    }

    @Bean
    @ConditionalOnMissingBean
    public AssistantExceptionHandler assistantExceptionHandler() {
        return new AssistantExceptionHandler();
    }

    @Bean
    public KnowledgeMaintenanceScheduler knowledgeMaintenanceScheduler(
            KnowledgeBundleLoader loader, AssistantChatService chatService) {
        return new KnowledgeMaintenanceScheduler(loader, chatService);
    }

    public static class KnowledgeMaintenanceScheduler {
        private final KnowledgeBundleLoader loader;
        private final AssistantChatService chatService;

        public KnowledgeMaintenanceScheduler(KnowledgeBundleLoader loader, AssistantChatService chatService) {
            this.loader = loader;
            this.chatService = chatService;
        }

        @Scheduled(fixedDelayString = "${cxl.ai.assistant.knowledge-reload-interval-ms:30000}",
                initialDelayString = "${cxl.ai.assistant.knowledge-reload-interval-ms:30000}")
        public void reloadKnowledgeIfChanged() {
            loader.reloadIfChanged();
        }

        @Scheduled(cron = "${cxl.ai.assistant.cleanup-cron:0 30 3 * * *}")
        public void cleanupExpiredSessions() {
            chatService.cleanupExpiredSessions(java.time.LocalDateTime.now());
        }
    }
}
