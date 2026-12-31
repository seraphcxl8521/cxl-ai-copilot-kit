package com.cxl.ai.copilot.core.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.lang.reflect.Array;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 可配置递归 PII 脱敏器：默认覆盖中国大陆手机号与 15/18 位身份证号，支持按字段名与正则扩展规则。
 * 注意：POJO 与 record 会被转换为 Map 后返回；银行卡号默认不启用，可通过 {@link Builder#addBankCardRule()} 开启。
 */
public class PiiSanitizer {

    public record MaskRule(Pattern pattern, String replacement) {
        public String apply(String text) {
            if (text == null || text.isEmpty()) {
                return text;
            }
            return pattern.matcher(text).replaceAll(replacement);
        }
    }

    private static final Pattern MOBILE = Pattern.compile("(?<!\\d)(1[3-9]\\d)\\d{4}(\\d{4})(?!\\d)");
    private static final Pattern ID_CARD = Pattern.compile(
            "(?<![0-9A-Za-z])([1-9]\\d{3})\\d{10}(\\d{3}[0-9Xx])(?![0-9A-Za-z])");
    private static final Pattern ID_CARD_15 = Pattern.compile(
            "(?<![0-9A-Za-z])([1-9]\\d{5})\\d{6}(\\d{3})(?![0-9A-Za-z])");
    private static final Pattern BANK_CARD = Pattern.compile("(?<!\\d)(\\d{4})\\d{8,11}(\\d{4})(?!\\d)");

    private static final Set<String> DEFAULT_MOBILE_KEYS = Set.of(
            "mobile", "phone", "contactmobile", "mobilephone", "telephone", "phonenumber");
    private static final Set<String> DEFAULT_ID_CARD_KEYS = Set.of(
            "idcard", "idcardno", "idno", "idnumber", "identitycard", "identityno", "certno");
    private static final Set<String> DEFAULT_BANK_KEYS = Set.of(
            "bankcard", "bankcardno", "cardno", "accountno", "accountnumber",
            "payeeaccount", "receivingaccount");

    private final ObjectMapper objectMapper;
    private final List<MaskRule> textRules;
    private final Map<String, List<MaskRule>> fieldRules;

    public PiiSanitizer(ObjectMapper objectMapper) {
        this(builder(objectMapper).buildState());
    }

    private PiiSanitizer(SanitizerState state) {
        this.objectMapper = state.objectMapper;
        this.textRules = List.copyOf(state.textRules);
        Map<String, List<MaskRule>> copied = new LinkedHashMap<>();
        state.fieldRules.forEach((key, rules) -> copied.put(key, List.copyOf(rules)));
        this.fieldRules = Map.copyOf(copied);
    }

    public static Builder builder(ObjectMapper objectMapper) {
        return new Builder(objectMapper);
    }

    public Object sanitize(Object value) {
        return sanitizeValue(value);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> sanitizeMap(Map<String, Object> value) {
        if (value == null) {
            return Map.of();
        }
        Object sanitized = sanitizeValue(value);
        if (sanitized instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((key, item) -> result.put(String.valueOf(key), item));
            return result;
        }
        return Map.of();
    }

    public String sanitizeText(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String output = text;
        for (MaskRule rule : textRules) {
            output = rule.apply(output);
        }
        return output;
    }

    private Object sanitizeValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String text) {
            return sanitizeText(text);
        }
        if (value instanceof Number || value instanceof Boolean || value instanceof Character) {
            return value;
        }
        if (value instanceof JsonNode node) {
            return sanitizeJson(node);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                result.put(key, sanitizeByKey(key, entry.getValue()));
            }
            return result;
        }
        if (value instanceof Iterable<?> iterable) {
            List<Object> result = new ArrayList<>();
            for (Object item : iterable) {
                result.add(sanitizeValue(item));
            }
            return result;
        }
        if (value.getClass().isArray()) {
            int length = Array.getLength(value);
            List<Object> result = new ArrayList<>(length);
            for (int i = 0; i < length; i++) {
                result.add(sanitizeValue(Array.get(value, i)));
            }
            return result;
        }
        if (value instanceof Record record) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (RecordComponent component : record.getClass().getRecordComponents()) {
                try {
                    Object fieldValue = component.getAccessor().invoke(record);
                    result.put(component.getName(), sanitizeByKey(component.getName(), fieldValue));
                } catch (ReflectiveOperationException ex) {
                    throw new IllegalStateException("Failed to sanitize record field: " + component.getName(), ex);
                }
            }
            return result;
        }
        if (isPojoLike(value.getClass())) {
            try {
                Map<String, Object> converted = objectMapper.convertValue(value,
                        new TypeReference<Map<String, Object>>() { });
                return sanitizeValue(converted);
            } catch (IllegalArgumentException ex) {
                return value;
            }
        }
        return value;
    }

    private Object sanitizeByKey(String key, Object value) {
        String normalized = normalizeKey(key);
        List<MaskRule> rules = fieldRules.get(normalized);
        if (value instanceof String text) {
            String masked = text;
            if (rules != null) {
                for (MaskRule rule : rules) {
                    masked = rule.apply(masked);
                }
            }
            return sanitizeText(masked);
        }
        if (value instanceof Number || value instanceof Character) {
            String raw = String.valueOf(value);
            String masked = raw;
            if (rules != null) {
                for (MaskRule rule : rules) {
                    masked = rule.apply(masked);
                }
            }
            String sanitized = sanitizeText(masked);
            return sanitized.equals(raw) ? value : sanitized;
        }
        if (value instanceof JsonNode node && node.isTextual() && rules != null) {
            String masked = node.asText();
            for (MaskRule rule : rules) {
                masked = rule.apply(masked);
            }
            return sanitizeText(masked);
        }
        if (rules != null && value instanceof JsonNode node && node.isNumber()) {
            String masked = node.asText();
            for (MaskRule rule : rules) {
                masked = rule.apply(masked);
            }
            return sanitizeText(masked);
        }
        return sanitizeValue(value);
    }

    private JsonNode sanitizeJson(JsonNode node) {
        if (node == null || node.isNull()) {
            return node;
        }
        if (node.isTextual()) {
            return TextNode.valueOf(sanitizeText(node.asText()));
        }
        if (node.isObject()) {
            ObjectNode result = objectMapper.createObjectNode();
            node.fields().forEachRemaining(entry -> {
                Object sanitized = sanitizeByKey(entry.getKey(), entry.getValue());
                if (sanitized instanceof JsonNode sanitizedNode) {
                    result.set(entry.getKey(), sanitizedNode);
                } else {
                    result.set(entry.getKey(), objectMapper.valueToTree(sanitized));
                }
            });
            return result;
        }
        if (node.isArray()) {
            ArrayNode result = objectMapper.createArrayNode();
            for (JsonNode item : node) {
                Object sanitized = sanitizeValue(item);
                if (sanitized instanceof JsonNode sanitizedNode) {
                    result.add(sanitizedNode);
                } else {
                    result.add(objectMapper.valueToTree(sanitized));
                }
            }
            return result;
        }
        return node;
    }

    private static boolean isPojoLike(Class<?> type) {
        if (type.isPrimitive() || type.isEnum() || type.isInterface()) {
            return false;
        }
        Package pkg = type.getPackage();
        if (pkg == null) {
            return false;
        }
        String name = pkg.getName();
        return !(name.startsWith("java.") || name.startsWith("javax.")
                || name.startsWith("jakarta.") || name.startsWith("com.fasterxml.jackson."));
    }

    private static String normalizeKey(String key) {
        return key == null ? "" : key.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
    }

    public static final class Builder {
        private final ObjectMapper objectMapper;
        private final SanitizerState state = new SanitizerState();

        private Builder(ObjectMapper objectMapper) {
            this.objectMapper = objectMapper;
            this.state.objectMapper = objectMapper;
            addFieldRule(DEFAULT_MOBILE_KEYS, MOBILE, "$1****$2");
            addFieldRule(DEFAULT_ID_CARD_KEYS, ID_CARD, "$1**********$2");
            addFieldRule(DEFAULT_ID_CARD_KEYS, ID_CARD_15, "$1******$2");
            state.textRules.add(new MaskRule(MOBILE, "$1****$2"));
            state.textRules.add(new MaskRule(ID_CARD, "$1**********$2"));
            state.textRules.add(new MaskRule(ID_CARD_15, "$1******$2"));
        }

        public Builder addTextRule(Pattern pattern, String replacement) {
            state.textRules.add(new MaskRule(pattern, replacement));
            return this;
        }

        public Builder addFieldRule(Pattern pattern, String replacement, String... fieldNames) {
            Set<String> keys = new LinkedHashSet<>();
            for (String fieldName : fieldNames) {
                keys.add(normalizeKey(fieldName));
            }
            return addFieldRule(keys, pattern, replacement);
        }

        public Builder addFieldRule(Set<String> fieldNames, Pattern pattern, String replacement) {
            MaskRule rule = new MaskRule(pattern, replacement);
            for (String fieldName : fieldNames) {
                String key = normalizeKey(fieldName);
                state.fieldRules.computeIfAbsent(key, ignored -> new ArrayList<>()).add(rule);
            }
            return this;
        }

        public Builder addBankCardRule() {
            state.textRules.add(new MaskRule(BANK_CARD, "$1********$2"));
            return addFieldRule(DEFAULT_BANK_KEYS, BANK_CARD, "$1********$2");
        }

        public PiiSanitizer build() {
            return new PiiSanitizer(state);
        }

        private SanitizerState buildState() {
            return state;
        }
    }

    private static final class SanitizerState {
        private ObjectMapper objectMapper;
        private final List<MaskRule> textRules = new ArrayList<>();
        private final Map<String, List<MaskRule>> fieldRules = new LinkedHashMap<>();
    }
}
