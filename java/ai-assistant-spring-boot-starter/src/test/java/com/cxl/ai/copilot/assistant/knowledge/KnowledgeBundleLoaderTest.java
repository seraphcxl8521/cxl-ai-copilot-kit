package com.cxl.ai.copilot.assistant.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.assistant.KnowledgeTestFixtures;
import com.cxl.ai.copilot.assistant.autoconfigure.AiAssistantProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KnowledgeBundleLoaderTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void loadsExternalDirectoryBundleAndVerifiesSha256(@TempDir Path tempDir) throws Exception {
        KnowledgeTestFixtures.writeBundle(tempDir, objectMapper);
        AiAssistantProperties properties = new AiAssistantProperties();
        properties.setKnowledgeDir(tempDir.toString());
        KnowledgeBundleLoader loader = new KnowledgeBundleLoader(objectMapper, properties);

        KnowledgeBundleLoader.KnowledgeBundle bundle = loader.bundle();
        assertTrue(bundle.external());
        assertEquals(3, bundle.chunks().size());
        assertEquals(3, bundle.routes().size());
        assertEquals(1, bundle.glossary().size());
        assertEquals(1, bundle.unsupported().size());
        assertEquals(1, bundle.guards().size());
        assertEquals(List.of(), loader.verifyAgainstManifest());

        properties.setFailOnChecksumMismatch(false);
        KnowledgeTestFixtures.overwriteManifestSha(tempDir, "deadbeef");
        loader.reload();
        assertEquals(List.of("knowledge-bundle.json.gz"), loader.verifyAgainstManifest());
    }

    @Test
    void failsFastWhenManifestShaMismatchesByDefault(@TempDir Path tempDir) throws Exception {
        KnowledgeTestFixtures.writeBundle(tempDir, objectMapper);
        AiAssistantProperties properties = new AiAssistantProperties();
        properties.setKnowledgeDir(tempDir.toString());
        KnowledgeBundleLoader loader = new KnowledgeBundleLoader(objectMapper, properties);
        assertEquals(3, loader.bundle().chunks().size());

        KnowledgeTestFixtures.overwriteManifestSha(tempDir, "deadbeef");
        assertThrows(IllegalStateException.class, loader::reload);
        assertEquals(3, loader.bundle().chunks().size());
    }

    @Test
    void reloadPicksUpUpdatedExternalBundle(@TempDir Path tempDir) throws Exception {
        KnowledgeTestFixtures.writeBundle(tempDir, objectMapper);
        AiAssistantProperties properties = new AiAssistantProperties();
        properties.setKnowledgeDir(tempDir.toString());
        KnowledgeBundleLoader loader = new KnowledgeBundleLoader(objectMapper, properties);
        assertEquals(3, loader.bundle().chunks().size());

        var changed = KnowledgeTestFixtures.defaultBundle();
        changed.put("chunks", List.of());
        KnowledgeTestFixtures.writeBundle(tempDir, objectMapper, changed);
        loader.reload();
        assertEquals(0, loader.bundle().chunks().size());
    }

    @Test
    void rejectsUnsupportedSchemaVersion(@TempDir Path tempDir) throws Exception {
        var changed = KnowledgeTestFixtures.defaultBundle();
        changed.put("schemaVersion", 1);
        KnowledgeTestFixtures.writeBundle(tempDir, objectMapper, changed);
        AiAssistantProperties properties = new AiAssistantProperties();
        properties.setKnowledgeDir(tempDir.toString());
        KnowledgeBundleLoader loader = new KnowledgeBundleLoader(objectMapper, properties);
        assertThrows(IllegalStateException.class, loader::bundle);
    }
}
