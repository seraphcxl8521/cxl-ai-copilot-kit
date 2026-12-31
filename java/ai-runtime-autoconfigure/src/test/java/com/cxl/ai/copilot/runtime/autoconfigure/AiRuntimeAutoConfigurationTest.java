package com.cxl.ai.copilot.runtime.autoconfigure;

import com.cxl.ai.copilot.core.principal.PrincipalResolver;
import com.cxl.ai.copilot.core.security.PiiSanitizer;
import com.cxl.ai.copilot.core.support.IdGenerator;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AiRuntimeAutoConfiguration.class));

    @Test
    void registersSharedRuntimeBeansAndHonorsOverrides() {
        runner.run(context -> {
            assertNull(context.getStartupFailure(), String.valueOf(context.getStartupFailure()));
            assertNotNull(context.getBean(PiiSanitizer.class));
            assertNotNull(context.getBean(PrincipalResolver.class));
            IdGenerator generator = context.getBean(IdGenerator.class);
            long first = generator.nextId();
            long second = generator.nextId();
            assertTrue(second > first);
            assertFalse(context.getBean(PrincipalResolver.class).resolveCurrent().isPresent());
        });
    }

    @Test
    void appliesConfiguredNodeIdToGeneratedIds() {
        runner.withPropertyValues("cxl.ai.runtime.node-id=7").run(context -> {
            IdGenerator generator = context.getBean(IdGenerator.class);
            long id = generator.nextId();
            long nodeId = (id >>> 12) & 0xFFL;
            assertTrue(nodeId == 7L, "nodeId bits should be 7 but were " + nodeId);
        });
    }
}
