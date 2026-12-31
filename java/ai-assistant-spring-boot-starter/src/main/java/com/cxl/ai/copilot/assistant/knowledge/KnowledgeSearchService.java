package com.cxl.ai.copilot.assistant.knowledge;

import com.cxl.ai.copilot.assistant.knowledge.KnowledgeBundleLoader.KnowledgeBundle;
import com.cxl.ai.copilot.core.principal.PrincipalContext;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class KnowledgeSearchService {

    private static final double K1 = 1.5;
    private static final double B = 0.75;
    private static final Set<String> STOP_WORDS = Set.of(
            "怎么", "如何", "什么", "为什么", "请问", "可以", "需要", "系统", "怎么在", "一个", "这个", "那个",
            "哪些", "哪里", "多少", "是否", "以及", "的话", "时候", "应该", "我们", "他们", "帮助", "助手"
    );

    private final KnowledgeBundleLoader loader;
    private volatile SearchIndex searchIndex;

    public KnowledgeSearchService(KnowledgeBundleLoader loader) {
        this.loader = loader;
    }

    private SearchIndex index() {
        KnowledgeBundle bundle = loader.bundle();
        SearchIndex current = searchIndex;
        if (current != null && current.bundle() == bundle) {
            return current;
        }
        SearchIndex rebuilt = buildIndex(bundle);
        searchIndex = rebuilt;
        return rebuilt;
    }

    private static SearchIndex buildIndex(KnowledgeBundle bundle) {
        List<TokenizedChunk> built = new ArrayList<>();
        long totalLength = 0;
        int index = 0;
        for (KnowledgeModels.Chunk chunk : bundle.chunks()) {
            List<String> tokens = tokenize(chunk.sectionTitle() + " " + chunk.content());
            built.add(new TokenizedChunk(chunk, tokens, frequencies(tokens), index++));
            totalLength += tokens.size();
        }
        double avgLength = index == 0 ? 1.0 : Math.max(1.0, (double) totalLength / index);
        return new SearchIndex(bundle, List.copyOf(built), avgLength);
    }

    private static Map<String, Integer> frequencies(List<String> tokens) {
        Map<String, Integer> frequencies = new HashMap<>();
        for (String token : tokens) {
            frequencies.merge(token, 1, Integer::sum);
        }
        return Map.copyOf(frequencies);
    }

    public KnowledgeBundle bundle() {
        return loader.bundle();
    }

    public List<KnowledgeModels.Chunk> allChunks() {
        return index().chunks().stream().map(TokenizedChunk::chunk).toList();
    }

    public KnowledgeModels.Chunk findSection(String docId, String sectionId) {
        if (docId == null || sectionId == null) {
            return null;
        }
        String normalizedDoc = docId.trim();
        String normalizedSection = sectionId.trim();
        if (!normalizedSection.startsWith("section-") && !normalizedSection.startsWith("#")) {
            normalizedSection = "section-" + normalizedSection;
        }
        for (KnowledgeModels.Chunk chunk : allChunks()) {
            if (chunk.docId().equals(normalizedDoc) && chunk.sectionId().equals(normalizedSection)) {
                return chunk;
            }
        }
        for (KnowledgeModels.Chunk chunk : allChunks()) {
            if (chunk.docId().equals(normalizedDoc) && chunk.sectionId().equals("section-" + normalizedSection)) {
                return chunk;
            }
        }
        return null;
    }

    public KnowledgeModels.Chunk findSection(PrincipalContext principal, String docId, String sectionId) {
        KnowledgeModels.Chunk chunk = findSection(docId, sectionId);
        return chunk != null && chunkVisible(chunk, principal) ? chunk : null;
    }

    public List<KnowledgeModels.Chunk> chunksForModule(PrincipalContext principal, String module) {
        if (module == null || module.isBlank()) {
            return index().chunks().stream()
                    .map(TokenizedChunk::chunk)
                    .filter(chunk -> chunkVisible(chunk, principal))
                    .toList();
        }
        String normalized = module.trim().toLowerCase(Locale.ROOT);
        return index().chunks().stream()
                .map(TokenizedChunk::chunk)
                .filter(chunk -> chunkVisible(chunk, principal))
                .filter(chunk -> normalized.equals(chunk.module())
                        || normalized.equals(chunk.docId())
                        || (chunk.docId() != null && chunk.docId().contains(normalized)))
                .toList();
    }

    public KnowledgeModels.SearchResult search(String query, String module, int limit, List<String> preferredModules) {
        return search(null, query, module, limit, preferredModules);
    }

    public KnowledgeModels.SearchResult search(PrincipalContext principal, String query, String module,
                                               int limit, List<String> preferredModules) {
        String normalizedQuery = query == null ? "" : query.trim();
        if (normalizedQuery.isEmpty()) {
            return new KnowledgeModels.SearchResult(List.of(), "EMPTY");
        }
        List<String> queryTokens = tokenize(normalizedQuery);
        if (queryTokens.isEmpty()) {
            return new KnowledgeModels.SearchResult(List.of(), "NO_TOKENS");
        }
        Map<String, Integer> queryFrequency = new HashMap<>();
        for (String token : queryTokens) {
            queryFrequency.merge(token, 1, Integer::sum);
        }
        String normalizedModule = module == null || module.isBlank() ? null : module.trim();
        List<KnowledgeModels.SearchHit> hits = new ArrayList<>();
        SearchIndex current = index();
        int n = Math.max(1, current.chunks().size());
        for (TokenizedChunk item : current.chunks()) {
            KnowledgeModels.Chunk chunk = item.chunk();
            if (!chunkVisible(chunk, principal)) {
                continue;
            }
            if (!matchesModule(chunk, normalizedModule, preferredModules)) {
                continue;
            }
            double score = bm25(item, queryFrequency, n, current);
            if (score <= 0.0) {
                continue;
            }
            if (chunk.priority() >= 3) {
                score *= 1.65;
            } else if (chunk.priority() == 2) {
                score *= 1.0;
            }
            if (normalizedModule != null && moduleMatches(chunk, normalizedModule)) {
                score *= 1.25;
            }
            if (chunk.content().contains(normalizedQuery)) {
                score += 4.0;
            }
            hits.add(new KnowledgeModels.SearchHit(chunk, round(score)));
        }
        hits.sort(Comparator
                .comparingDouble(KnowledgeModels.SearchHit::score).reversed()
                .thenComparing(hit -> hit.chunk().priority(), Comparator.reverseOrder())
                .thenComparing(hit -> hit.chunk().id()));
        int safeLimit = Math.max(1, limit);
        List<KnowledgeModels.SearchHit> limited = hits.size() <= safeLimit ? hits : hits.subList(0, safeLimit);
        return new KnowledgeModels.SearchResult(List.copyOf(limited), "BM25");
    }

    public List<KnowledgeModels.SearchHit> searchTop(PrincipalContext principal, String query, String module, int limit) {
        return search(principal, query, module, limit, List.of()).hits();
    }

    public KnowledgeModels.SearchHit bestGuardMatch(String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        String normalized = query.toLowerCase(Locale.ROOT);
        double best = 0.0;
        KnowledgeModels.Chunk bestChunk = null;
        for (KnowledgeModels.GuardRule rule : bundle().guards()) {
            int matched = 0;
            int longestTrigger = 0;
            for (String trigger : rule.triggers()) {
                if (trigger != null && normalized.contains(trigger.toLowerCase(Locale.ROOT))) {
                    matched += 1;
                    longestTrigger = Math.max(longestTrigger, trigger.length());
                }
            }
            if (matched == 0) {
                continue;
            }
            if (matched == 1 && longestTrigger < 3) {
                continue;
            }
            double score = matched * 2.0;
            if (score > best) {
                best = score;
                bestChunk = new KnowledgeModels.Chunk(
                        "guard:" + rule.id(),
                        "guard-" + rule.module(),
                        "常见拦截排查",
                        "guard-" + rule.id(),
                        rule.answer(),
                        rule.module(),
                        "guard",
                        3,
                        rule.answer(),
                        List.of()
                );
            }
        }
        if (bestChunk == null) {
            return null;
        }
        return new KnowledgeModels.SearchHit(bestChunk, best);
    }

    public KnowledgeModels.UnsupportedItem matchUnsupported(String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        String normalized = query.toLowerCase(Locale.ROOT);
        KnowledgeModels.UnsupportedItem best = null;
        int bestScore = 0;
        for (KnowledgeModels.UnsupportedItem item : bundle().unsupported()) {
            int score = 0;
            for (String trigger : item.triggers()) {
                if (trigger != null && normalized.contains(trigger.toLowerCase(Locale.ROOT))) {
                    score += trigger.length() >= 2 ? 1 : 0;
                }
            }
            if (score > bestScore) {
                bestScore = score;
                best = item;
            }
        }
        return bestScore > 0 ? best : null;
    }

    public List<KnowledgeModels.GlossaryTerm> lookupGlossary(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return List.of();
        }
        String normalized = keyword.trim().toLowerCase(Locale.ROOT);
        return bundle().glossary().stream()
                .filter(term -> contains(term.term(), normalized)
                        || term.term().toLowerCase(Locale.ROOT).contains(normalized)
                        || contains(term.english(), normalized)
                        || contains(term.description(), normalized))
                .sorted(Comparator.comparing(KnowledgeModels.GlossaryTerm::term))
                .toList();
    }

    private static boolean contains(String value, String lowerKeyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(lowerKeyword);
    }

    public boolean chunkVisible(KnowledgeModels.Chunk chunk, PrincipalContext principal) {
        List<String> audience = chunk.audience();
        if (audience == null || audience.isEmpty()) {
            return true;
        }
        if (principal == null) {
            return false;
        }
        if (principal.superScope()) {
            return true;
        }
        return audience.contains(principal.audience());
    }

    public boolean routeVisible(KnowledgeModels.Route route, PrincipalContext principal) {
        if (principal == null) {
            return false;
        }
        if (route.audience() != null && !route.audience().isEmpty()
                && !principal.superScope() && !route.audience().contains(principal.audience())) {
            return false;
        }
        if (route.authorities() == null || route.authorities().isEmpty()) {
            return true;
        }
        if (principal.superScope()) {
            return true;
        }
        return route.authorities().stream().anyMatch(principal::hasAuthority);
    }

    public List<KnowledgeModels.Route> permittedRoutes(PrincipalContext principal) {
        if (principal == null) {
            return List.of();
        }
        List<KnowledgeModels.Route> permitted = new ArrayList<>();
        for (KnowledgeModels.Route route : bundle().routes()) {
            if (routeVisible(route, principal)) {
                permitted.add(route);
            }
        }
        permitted.sort(Comparator.comparing(KnowledgeModels.Route::path));
        return List.copyOf(permitted);
    }

    public List<KnowledgeModels.Route> lookupPermittedRoutes(PrincipalContext principal, String keyword, int limit) {
        List<KnowledgeModels.Route> permitted = permittedRoutes(principal);
        if (keyword == null || keyword.isBlank()) {
            return permitted.stream().limit(limit).toList();
        }
        String normalized = keyword.trim().toLowerCase(Locale.ROOT);
        List<KnowledgeModels.Route> scored = permitted.stream()
                .filter(route -> route.title() != null && route.title().toLowerCase(Locale.ROOT).contains(normalized)
                        || route.path().toLowerCase(Locale.ROOT).contains(normalized)
                        || route.title() != null && normalized.contains(route.title().toLowerCase(Locale.ROOT))
                        || route.module() != null && route.module().toLowerCase(Locale.ROOT).contains(normalized))
                .toList();
        if (!scored.isEmpty()) {
            return scored.stream().limit(limit).toList();
        }
        List<KnowledgeModels.Route> expanded = new ArrayList<>();
        for (KnowledgeModels.Route route : permitted) {
            if (routeMatchesKeyword(route, normalized)) {
                expanded.add(route);
            }
        }
        return expanded.stream().limit(limit).toList();
    }

    public List<KnowledgeModels.Route> routesForPaths(List<String> paths, PrincipalContext principal) {
        if (paths == null || paths.isEmpty()) {
            return List.of();
        }
        List<KnowledgeModels.Route> permitted = permittedRoutes(principal);
        List<KnowledgeModels.Route> result = new ArrayList<>();
        for (String path : paths) {
            permitted.stream()
                    .filter(route -> route.path().equals(path))
                    .findFirst()
                    .ifPresent(result::add);
        }
        return List.copyOf(result);
    }

    public KnowledgeModels.Route routeForPath(PrincipalContext principal, String currentPath) {
        if (currentPath == null || currentPath.isBlank()) {
            return null;
        }
        String path = currentPath.trim();
        KnowledgeModels.Route best = null;
        for (KnowledgeModels.Route route : permittedRoutes(principal)) {
            String routePath = route.path();
            if (routePath == null) {
                continue;
            }
            boolean matches = path.equals(routePath)
                    || (!routePath.equals("/") && path.startsWith(routePath.endsWith("/")
                    ? routePath : routePath + "/"));
            if (matches && (best == null || routePath.length() > best.path().length())) {
                best = route;
            }
        }
        return best;
    }

    public String moduleFromPath(PrincipalContext principal, String currentPath) {
        KnowledgeModels.Route route = routeForPath(principal, currentPath);
        if (route != null && route.module() != null && !route.module().isBlank()) {
            return route.module();
        }
        if (currentPath == null || currentPath.isBlank()) {
            return null;
        }
        String trimmed = currentPath.startsWith("/") ? currentPath.substring(1) : currentPath;
        int slash = trimmed.indexOf('/');
        String first = slash < 0 ? trimmed : trimmed.substring(0, slash);
        return first.isBlank() ? null : first;
    }

    private boolean matchesModule(KnowledgeModels.Chunk chunk, String module, List<String> preferredModules) {
        if (module == null || module.isBlank()) {
            return true;
        }
        if (moduleMatches(chunk, module)) {
            return true;
        }
        if (preferredModules == null) {
            return false;
        }
        return preferredModules.stream().anyMatch(candidate -> moduleMatches(chunk, candidate));
    }

    private boolean moduleMatches(KnowledgeModels.Chunk chunk, String module) {
        String normalized = module.toLowerCase(Locale.ROOT);
        if (chunk.module() != null && normalized.equals(chunk.module().toLowerCase(Locale.ROOT))) {
            return true;
        }
        return chunk.docId() != null && chunk.docId().toLowerCase(Locale.ROOT).contains(normalized);
    }

    private boolean routeMatchesKeyword(KnowledgeModels.Route route, String keyword) {
        String haystack = ((route.title() == null ? "" : route.title()) + " "
                + (route.path() == null ? "" : route.path()) + " "
                + (route.module() == null ? "" : route.module())).toLowerCase(Locale.ROOT);
        if (haystack.contains(keyword)) {
            return true;
        }
        for (int i = 0; i < keyword.length() - 1; i += 1) {
            String pair = keyword.substring(i, i + 2);
            if (pair.length() == 2 && haystack.contains(pair)) {
                return true;
            }
        }
        return false;
    }

    private double bm25(TokenizedChunk item, Map<String, Integer> queryFrequency, int documentCount,
                        SearchIndex current) {
        double score = 0.0;
        double docLength = Math.max(1, item.tokens().size());
        Map<String, Integer> frequencies = item.frequencies();
        for (Map.Entry<String, Integer> entry : queryFrequency.entrySet()) {
            String token = entry.getKey();
            int tf = frequencies.getOrDefault(token, 0);
            if (tf == 0) {
                continue;
            }
            int df = documentFrequency(token, current);
            double idf = Math.log(1.0 + (documentCount - df + 0.5) / (df + 0.5));
            double numerator = tf * (K1 + 1.0);
            double denominator = tf + K1 * (1.0 - B + B * docLength / current.avgLength());
            double tokenScore = idf * numerator / denominator;
            if (token.length() == 2 && isChineseToken(token)) {
                tokenScore *= 1.2;
            }
            if (token.length() >= 3) {
                tokenScore *= 1.5;
            }
            score += tokenScore * (1.0 + Math.min(2, entry.getValue() - 1) * 0.3);
        }
        return score;
    }

    private int documentFrequency(String token, SearchIndex current) {
        int df = 0;
        for (TokenizedChunk item : current.chunks()) {
            if (item.frequencies().containsKey(token)) {
                df += 1;
            }
        }
        return df;
    }

    private boolean isChineseToken(String token) {
        return token.chars().anyMatch(ch -> Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN);
    }

    public static List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String normalized = text.toLowerCase(Locale.ROOT);
        List<String> tokens = new ArrayList<>();
        StringBuilder ascii = new StringBuilder();
        StringBuilder han = new StringBuilder();
        for (int i = 0; i < normalized.length(); i += 1) {
            char ch = normalized.charAt(i);
            boolean isHan = Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN;
            if (isHan) {
                flushAscii(ascii, tokens);
                han.append(ch);
                continue;
            }
            if (Character.isLetterOrDigit(ch)) {
                flushHan(han, tokens);
                ascii.append(ch);
                continue;
            }
            flushAscii(ascii, tokens);
            flushHan(han, tokens);
        }
        flushAscii(ascii, tokens);
        flushHan(han, tokens);
        return tokens;
    }

    private static void flushAscii(StringBuilder builder, List<String> tokens) {
        if (builder.isEmpty()) {
            return;
        }
        String token = builder.toString();
        builder.setLength(0);
        if (token.length() >= 2 && !STOP_WORDS.contains(token)) {
            tokens.add(token);
        }
    }

    private static void flushHan(StringBuilder builder, List<String> tokens) {
        if (builder.isEmpty()) {
            return;
        }
        String run = builder.toString();
        builder.setLength(0);
        if (run.length() == 1) {
            return;
        }
        for (int i = 0; i < run.length() - 1; i += 1) {
            String bigram = run.substring(i, i + 2);
            if (!STOP_WORDS.contains(bigram)) {
                tokens.add(bigram);
            }
        }
        if (run.length() <= 4 && !STOP_WORDS.contains(run)) {
            tokens.add(run);
        }
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    public static String sha256(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private record SearchIndex(KnowledgeBundle bundle, List<TokenizedChunk> chunks, double avgLength) {
    }

    private record TokenizedChunk(KnowledgeModels.Chunk chunk, List<String> tokens,
                                  Map<String, Integer> frequencies, int index) {
    }
}
