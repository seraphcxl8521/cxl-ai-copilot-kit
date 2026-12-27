package com.cxl.ai.copilot.assistant;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

public final class KnowledgeTestFixtures {

    private KnowledgeTestFixtures() {
    }

    public static Path writeBundle(Path dir, ObjectMapper objectMapper) throws IOException {
        return writeBundle(dir, objectMapper, defaultBundle());
    }

    public static Map<String, Object> defaultBundle() {
        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("schemaVersion", 2);
        bundle.put("version", "1.0.0");
        bundle.put("generator", "@cxl-ai/knowledge-bundle-cli");
        bundle.put("chunks", List.of(
                chunk("orders#1", "orders", "订单管理", "section-1", "创建订单",
                        "创建订单需要选择客户并填写商品数量，确认库存后提交订单。订单提交后进入待审核状态。",
                        "orders", "help", 3, List.of("TENANT")),
                chunk("orders#2", "orders", "订单管理", "section-2", "审核订单",
                        "审核人员核对金额与数量无误后点击通过，审核记录会保留在操作日志中。",
                        "orders", "help", 3, List.of("TENANT")),
                chunk("warehouse#1", "warehouse", "仓储管理", "section-1", "入库流程",
                        "货物到达仓库后登记入库单并核对批次数量，确认无误后完成入库操作。",
                        "warehouse", "help", 3, List.of("DISTRIBUTOR"))
        ));
        bundle.put("routes", List.of(
                route("/orders", "订单列表", "orders", List.of("ORDER_VIEW"), List.of("TENANT"),
                        List.of("如何创建订单？", "订单如何审核？")),
                route("/warehouse", "仓储列表", "warehouse", List.of("WAREHOUSE_VIEW"), List.of("DISTRIBUTOR"),
                        List.of("如何登记入库？")),
                route("/public", "工作台", "dashboard", List.of(), List.of(), List.of("查看工作台"))
        ));
        bundle.put("glossary", List.of(Map.of(
                "id", "订单", "term", "订单", "english", "Order", "module", "orders",
                "description", "订单是客户提交的购买请求记录。"
        )));
        bundle.put("unsupported", List.of(Map.of(
                "id", "unsupported-1", "docTitle", "帮助规格", "module", "orders",
                "text", "当前系统不支持批量导入历史订单。", "triggers", List.of("批量导入")
        )));
        bundle.put("guards", List.of(Map.of(
                "id", "guard-1", "module", "orders", "triggerText", "Amount is wrong",
                "answer", "金额填写有误时请核对订单明细后重新提交。", "triggers", List.of("金额", "审核")
        )));
        return bundle;
    }

    private static Map<String, Object> chunk(String id, String docId, String docTitle, String sectionId,
                                             String sectionTitle, String content, String module, String source,
                                             int priority, List<String> audience) {
        Map<String, Object> chunk = new LinkedHashMap<>();
        chunk.put("id", id);
        chunk.put("docId", docId);
        chunk.put("docTitle", docTitle);
        chunk.put("sectionId", sectionId);
        chunk.put("sectionTitle", sectionTitle);
        chunk.put("content", content);
        chunk.put("module", module);
        chunk.put("source", source);
        chunk.put("priority", priority);
        chunk.put("audience", audience);
        return chunk;
    }

    private static Map<String, Object> route(String path, String title, String module, List<String> authorities,
                                             List<String> audience, List<String> suggestedQuestions) {
        Map<String, Object> route = new LinkedHashMap<>();
        route.put("path", path);
        route.put("title", title);
        route.put("module", module);
        route.put("authorities", authorities);
        route.put("audience", audience);
        route.put("suggestedQuestions", suggestedQuestions);
        route.put("dynamic", false);
        return route;
    }

    public static Path writeBundle(Path dir, ObjectMapper objectMapper, Map<String, Object> bundle) throws IOException {
        Files.createDirectories(dir);
        String payloadText = objectMapper.writeValueAsString(bundle);
        byte[] compressed = gzip(payloadText);
        Files.write(dir.resolve("knowledge-bundle.json.gz"), compressed);
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("version", "1.0.0");
        manifest.put("generator", "@cxl-ai/knowledge-bundle-cli");
        manifest.put("bundleFile", "knowledge-bundle.json.gz");
        manifest.put("chunkCount", ((List<?>) bundle.get("chunks")).size());
        manifest.put("helpDocCount", 2);
        manifest.put("specDocCount", 0);
        manifest.put("routeCount", ((List<?>) bundle.get("routes")).size());
        manifest.put("glossaryCount", ((List<?>) bundle.get("glossary")).size());
        manifest.put("unsupportedCount", ((List<?>) bundle.get("unsupported")).size());
        manifest.put("guardCount", ((List<?>) bundle.get("guards")).size());
        manifest.put("bundleBytes", compressed.length);
        manifest.put("payloadBytes", payloadText.getBytes(StandardCharsets.UTF_8).length);
        manifest.put("sha256", sha256(payloadText));
        Files.writeString(dir.resolve("manifest.json"), objectMapper.writeValueAsString(manifest));
        return dir;
    }

    public static void overwriteManifestSha(Path dir, String sha) throws IOException {
        Map<String, Object> manifest = new ObjectMapper().readValue(
                Files.readString(dir.resolve("manifest.json")), Map.class);
        manifest.put("sha256", sha);
        Files.writeString(dir.resolve("manifest.json"), new ObjectMapper().writeValueAsString(manifest));
    }

    private static byte[] gzip(String payloadText) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(payloadText.getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    private static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
