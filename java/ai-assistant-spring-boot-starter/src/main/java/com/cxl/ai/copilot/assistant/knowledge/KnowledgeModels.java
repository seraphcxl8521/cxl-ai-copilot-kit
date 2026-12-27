package com.cxl.ai.copilot.assistant.knowledge;

import java.util.List;

public final class KnowledgeModels {

    private KnowledgeModels() {
    }

    public record Manifest(
            String version,
            String generator,
            String bundleFile,
            int chunkCount,
            int helpDocCount,
            int specDocCount,
            int routeCount,
            int glossaryCount,
            int unsupportedCount,
            int guardCount,
            int bundleBytes,
            int payloadBytes,
            String sha256
    ) {
    }

    public record Chunk(
            String id,
            String docId,
            String docTitle,
            String sectionId,
            String sectionTitle,
            String module,
            String source,
            int priority,
            String content,
            List<String> audience
    ) {
        public Chunk {
            audience = audience == null ? List.of() : List.copyOf(audience);
        }

        public String referenceId() {
            return docId + "#" + sectionId;
        }
    }

    public record Route(
            String path,
            String title,
            String module,
            List<String> authorities,
            List<String> audience,
            List<String> suggestedQuestions,
            boolean dynamic
    ) {
        public Route {
            authorities = authorities == null ? List.of() : List.copyOf(authorities);
            audience = audience == null ? List.of() : List.copyOf(audience);
            suggestedQuestions = suggestedQuestions == null ? List.of() : List.copyOf(suggestedQuestions);
        }
    }

    public record GlossaryTerm(
            String id,
            String term,
            String english,
            String module,
            String description
    ) {
    }

    public record UnsupportedItem(
            String id,
            String docTitle,
            String module,
            String text,
            List<String> triggers
    ) {
        public UnsupportedItem {
            triggers = triggers == null ? List.of() : List.copyOf(triggers);
        }
    }

    public record GuardRule(
            String id,
            String module,
            String triggerText,
            String answer,
            List<String> triggers
    ) {
        public GuardRule {
            triggers = triggers == null ? List.of() : List.copyOf(triggers);
        }
    }

    public record SearchHit(Chunk chunk, double score) {
    }

    public record SearchResult(List<SearchHit> hits, String mode) {
    }
}
