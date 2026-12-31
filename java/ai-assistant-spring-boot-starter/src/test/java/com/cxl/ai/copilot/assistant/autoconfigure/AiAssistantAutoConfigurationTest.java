package com.cxl.ai.copilot.assistant.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.assistant.KnowledgeTestFixtures;
import com.cxl.ai.copilot.assistant.store.AssistantMessageStore;
import com.cxl.ai.copilot.assistant.store.AssistantSessionStore;
import com.cxl.ai.copilot.assistant.store.InMemoryAssistantMessageStore;
import com.cxl.ai.copilot.assistant.store.InMemoryAssistantSessionStore;
import com.cxl.ai.copilot.assistant.store.JdbcAssistantMessageStore;
import com.cxl.ai.copilot.assistant.store.JdbcAssistantSessionStore;
import com.cxl.ai.copilot.runtime.autoconfigure.AiRuntimeAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.lang.reflect.Proxy;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class AiAssistantAutoConfigurationTest {

    private ApplicationContextRunner runner(Path tempDir) throws Exception {
        KnowledgeTestFixtures.writeBundle(tempDir, new ObjectMapper());
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AiRuntimeAutoConfiguration.class, AiAssistantAutoConfiguration.class))
                .withPropertyValues("cxl.ai.assistant.knowledge-dir=" + tempDir);
    }

    private JdbcClient fakeJdbcClient() {
        return (JdbcClient) Proxy.newProxyInstance(
                JdbcClient.class.getClassLoader(),
                new Class<?>[]{JdbcClient.class},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "toString" -> "fakeJdbcClient";
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            default -> null;
                        };
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    void assemblesInMemoryStoresWhenNoJdbcClientBeanIsPresent(@TempDir Path tempDir) throws Exception {
        runner(tempDir).run(context -> {
            assertNull(context.getStartupFailure(), String.valueOf(context.getStartupFailure()));
            assertNotNull(context.getBean(AssistantMessageStore.class));
            assertNotNull(context.getBean(AssistantSessionStore.class));
            assertInstanceOf(InMemoryAssistantMessageStore.class,
                    context.getBean(AssistantMessageStore.class));
            assertInstanceOf(InMemoryAssistantSessionStore.class,
                    context.getBean(AssistantSessionStore.class));
        });
    }

    @Test
    void assemblesJdbcStoresWhenJdbcClientBeanIsPresent(@TempDir Path tempDir) throws Exception {
        runner(tempDir)
                .withBean("jdbcClient", JdbcClient.class, this::fakeJdbcClient)
                .run(context -> {
                    assertNull(context.getStartupFailure(), String.valueOf(context.getStartupFailure()));
                    assertInstanceOf(JdbcAssistantMessageStore.class,
                            context.getBean(AssistantMessageStore.class));
                    assertInstanceOf(JdbcAssistantSessionStore.class,
                            context.getBean(AssistantSessionStore.class));
                });
    }
}
