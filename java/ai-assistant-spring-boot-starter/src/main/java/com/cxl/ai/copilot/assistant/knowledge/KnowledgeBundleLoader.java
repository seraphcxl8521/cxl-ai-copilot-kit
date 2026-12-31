package com.cxl.ai.copilot.assistant.knowledge;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.assistant.autoconfigure.AiAssistantProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

public class KnowledgeBundleLoader {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBundleLoader.class);
    private static final String BUNDLE_FILE = "knowledge-bundle.json.gz";
    private static final String MANIFEST_FILE = "manifest.json";
    private static final int SUPPORTED_SCHEMA_VERSION = 2;

    private final ObjectMapper objectMapper;
    private final AiAssistantProperties properties;
    private volatile KnowledgeBundle bundle;
    private volatile long loadedManifestModified = -1L;
    private volatile boolean warnedMissingExternal;

    public KnowledgeBundleLoader(ObjectMapper objectMapper, AiAssistantProperties properties) {
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public synchronized void load() {
        try {
            KnowledgeBundle loaded = readBundle();
            List<String> mismatched = verifyAgainstManifest(loaded);
            if (!mismatched.isEmpty()) {
                if (properties.isVerifyChecksum() && properties.isFailOnChecksumMismatch()) {
                    throw new IllegalStateException(
                            "KnowledgeBundle sha256 does not match manifest: " + mismatched);
                }
                log.warn("KnowledgeBundle sha256 does not match manifest: {}", mismatched);
            }
            Path external = externalDirectory();
            long manifestModified = -1L;
            if (external != null) {
                Path manifestFile = external.resolve(MANIFEST_FILE);
                manifestModified = Files.isRegularFile(manifestFile)
                        ? Files.getLastModifiedTime(manifestFile).toMillis() : -1L;
            }
            this.bundle = loaded;
            this.loadedManifestModified = manifestModified;
            log.info("KnowledgeBundle loaded: {} chunks, {} routes, {} glossary terms, {} unsupported boundaries",
                    loaded.chunks().size(), loaded.routes().size(),
                    loaded.glossary().size(), loaded.unsupported().size());
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load KnowledgeBundle", ex);
        }
    }

    public void reload() {
        load();
    }

    public boolean reloadIfChanged() {
        Path external = externalDirectory();
        if (external == null) {
            return false;
        }
        Path manifestFile = external.resolve(MANIFEST_FILE);
        if (!Files.isRegularFile(manifestFile)) {
            return false;
        }
        try {
            long modified = Files.getLastModifiedTime(manifestFile).toMillis();
            if (modified != loadedManifestModified) {
                try {
                    load();
                    log.info("KnowledgeBundle reloaded from external directory override");
                    return true;
                } catch (RuntimeException ex) {
                    log.warn("KnowledgeBundle reload failed, keeping previous bundle: {}", ex.getMessage());
                    return false;
                }
            }
            return false;
        } catch (IOException ex) {
            log.warn("Failed to check external KnowledgeBundle manifest: {}", ex.getMessage());
            return false;
        }
    }

    public KnowledgeBundle bundle() {
        KnowledgeBundle current = bundle;
        if (current == null) {
            synchronized (this) {
                if (bundle == null) {
                    load();
                }
                current = bundle;
            }
        }
        return current;
    }

    public List<String> verifyAgainstManifest() throws IOException {
        return verifyAgainstManifest(bundle());
    }

    private List<String> verifyAgainstManifest(KnowledgeBundle current) {
        if (!properties.isVerifyChecksum()
                || current.manifest() == null || current.manifest().sha256() == null) {
            return List.of();
        }
        if (!current.manifest().sha256().equals(KnowledgeSearchService.sha256(current.payloadText()))) {
            return List.of(current.manifest().bundleFile() == null
                    ? BUNDLE_FILE : current.manifest().bundleFile());
        }
        return List.of();
    }

    private KnowledgeBundle readBundle() throws IOException {
        Path external = externalDirectory();
        KnowledgeModels.Manifest manifest = readManifest(external);
        String bundleFile = manifest.bundleFile() == null || manifest.bundleFile().isBlank()
                ? BUNDLE_FILE : manifest.bundleFile();
        byte[] compressed = readBytes(external, bundleFile);
        if (compressed == null) {
            throw new IOException("Missing knowledge bundle artifact: " + bundleFile);
        }
        String payloadText = gunzip(compressed);
        JsonNode root = objectMapper.readTree(payloadText);
        JsonNode schemaVersion = root.get("schemaVersion");
        if (schemaVersion == null || !schemaVersion.isInt()
                || schemaVersion.asInt() != SUPPORTED_SCHEMA_VERSION) {
            throw new IOException("Unsupported knowledge bundle schemaVersion: "
                    + (schemaVersion == null ? "missing" : schemaVersion.asText()));
        }
        List<KnowledgeModels.Chunk> chunks = readList(root, "chunks", new TypeReference<>() {});
        List<KnowledgeModels.Route> routes = readList(root, "routes", new TypeReference<>() {});
        List<KnowledgeModels.GlossaryTerm> glossary = readList(root, "glossary", new TypeReference<>() {});
        List<KnowledgeModels.UnsupportedItem> unsupported = readList(root, "unsupported", new TypeReference<>() {});
        List<KnowledgeModels.GuardRule> guards = readList(root, "guards", new TypeReference<>() {});
        return new KnowledgeBundle(
                manifest,
                List.copyOf(chunks),
                List.copyOf(routes),
                List.copyOf(glossary),
                List.copyOf(unsupported),
                List.copyOf(guards),
                payloadText,
                external != null
        );
    }

    private KnowledgeModels.Manifest readManifest(Path external) throws IOException {
        String content = readText(external, MANIFEST_FILE);
        if (content == null) {
            throw new IOException("Missing knowledge bundle artifact: " + MANIFEST_FILE);
        }
        return objectMapper.readValue(content, KnowledgeModels.Manifest.class);
    }

    private <T> List<T> readList(JsonNode root, String field, TypeReference<List<T>> type) throws IOException {
        JsonNode node = root.get(field);
        if (node == null || !node.isArray()) {
            return List.of();
        }
        return objectMapper.convertValue(node, type);
    }

    private String gunzip(byte[] compressed) throws IOException {
        try (GZIPInputStream stream = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private Path externalDirectory() {
        String configured = properties.getKnowledgeDir();
        if (configured == null || configured.isBlank()) {
            return null;
        }
        Path dir = Path.of(configured.trim()).toAbsolutePath().normalize();
        if (!Files.isDirectory(dir)) {
            if (!warnedMissingExternal) {
                warnedMissingExternal = true;
                log.warn("cxl.ai.assistant.knowledge-dir does not exist, falling back to classpath bundle: {}", dir);
            }
            return null;
        }
        return dir;
    }

    private byte[] readBytes(Path external, String name) throws IOException {
        if (external != null) {
            Path candidate = external.resolve(name);
            if (Files.isRegularFile(candidate)) {
                return Files.readAllBytes(candidate);
            }
        }
        try (InputStream stream = getClass().getResourceAsStream("/knowledge-bundle/" + name)) {
            if (stream == null) {
                return null;
            }
            return stream.readAllBytes();
        }
    }

    private String readText(Path external, String name) throws IOException {
        if (external != null) {
            Path candidate = external.resolve(name);
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate);
            }
        }
        byte[] bytes = readBytes(null, name);
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    public record KnowledgeBundle(
            KnowledgeModels.Manifest manifest,
            List<KnowledgeModels.Chunk> chunks,
            List<KnowledgeModels.Route> routes,
            List<KnowledgeModels.GlossaryTerm> glossary,
            List<KnowledgeModels.UnsupportedItem> unsupported,
            List<KnowledgeModels.GuardRule> guards,
            String payloadText,
            boolean external
    ) {
        public List<KnowledgeModels.Chunk> helpChunks() {
            List<KnowledgeModels.Chunk> result = new ArrayList<>();
            for (KnowledgeModels.Chunk chunk : chunks) {
                if ("help".equals(chunk.source())) {
                    result.add(chunk);
                }
            }
            return result;
        }
    }
}
