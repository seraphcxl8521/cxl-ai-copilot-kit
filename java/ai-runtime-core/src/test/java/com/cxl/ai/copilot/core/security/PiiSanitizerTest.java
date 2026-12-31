package com.cxl.ai.copilot.core.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PiiSanitizerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void masksMobileAndIdCardInTextAndKeyedFields() {
        PiiSanitizer sanitizer = new PiiSanitizer(objectMapper);
        assertEquals("联系 138****1234 或 139****5678", sanitizer.sanitizeText("联系 13812341234 或 13912345678"));
        assertEquals("证件 1101**********1234", sanitizer.sanitizeText("证件 110101199001011234"));
        assertEquals("证件 110101******123", sanitizer.sanitizeText("证件 110101900101123"));

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("customerMobile", "13812341234");
        input.put("id_card_no", "110101199001011234");
        input.put("summary", "客户电话 13912345678");
        input.put("nested", List.of(Map.of("phone", "13612345678")));
        @SuppressWarnings("unchecked")
        Map<String, Object> sanitized = sanitizer.sanitizeMap(input);
        assertEquals("138****1234", sanitized.get("customerMobile"));
        assertEquals("1101**********1234", sanitized.get("id_card_no"));
        assertEquals("客户电话 139****5678", sanitized.get("summary"));
        assertFalse(String.valueOf(sanitized).contains("13812341234"));
        assertFalse(String.valueOf(sanitized).contains("110101199001011234"));
        assertTrue(String.valueOf(sanitized).contains("136****5678"));
    }

    @Test
    void recursivelySanitizesJsonNodeRecordArrayAndPojo() throws Exception {
        PiiSanitizer sanitizer = new PiiSanitizer(objectMapper);
        JsonNode node = objectMapper.readTree("{\"mobile\":\"13812341234\",\"items\":[{\"idCard\":\"110101199001011234\"}]}");
        JsonNode sanitizedNode = (JsonNode) sanitizer.sanitize(node);
        assertEquals("138****1234", sanitizedNode.path("mobile").asText());
        assertEquals("1101**********1234", sanitizedNode.path("items").get(0).path("idCard").asText());

        SampleRecord record = new SampleRecord("13812341234", new String[]{"13912345678"});
        @SuppressWarnings("unchecked")
        Map<String, Object> sanitizedRecord = (Map<String, Object>) sanitizer.sanitize(record);
        assertEquals("138****1234", sanitizedRecord.get("mobile"));
        assertTrue(String.valueOf(sanitizedRecord.get("phones")).contains("139****5678"));

        SampleDto dto = new SampleDto();
        dto.setTelephone("13612345678");
        @SuppressWarnings("unchecked")
        Map<String, Object> sanitizedDto = (Map<String, Object>) sanitizer.sanitize(dto);
        assertEquals("136****5678", sanitizedDto.get("telephone"));
    }

    @Test
    void supportsExtensionRulesForBankCardAndReceivingAccount() throws Exception {
        PiiSanitizer sanitizer = PiiSanitizer.builder(objectMapper)
                .addBankCardRule()
                .addTextRule(Pattern.compile("(?<![\\w])SEC-[A-Z0-9]{4}"), "SEC-****")
                .build();
        assertEquals("卡号 6222********1234", sanitizer.sanitizeText("卡号 6222021234567891234"));
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("receivingAccount", "6222021234567891234");
        input.put("token", "SEC-ABCD");
        @SuppressWarnings("unchecked")
        Map<String, Object> sanitized = sanitizer.sanitizeMap(input);
        assertEquals("6222********1234", sanitized.get("receivingAccount"));
        assertEquals("SEC-****", sanitized.get("token"));

        JsonNode node = objectMapper.readTree("{\"bankCardNo\":\"6222021234567891234\"}");
        assertEquals("6222********1234", ((JsonNode) sanitizer.sanitize(node)).path("bankCardNo").asText());
    }

    @Test
    void masksNumericMobileAndIdCardValuesUnderSensitiveKeys() {
        PiiSanitizer sanitizer = new PiiSanitizer(objectMapper);
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("mobile", 13812341234L);
        input.put("customerMobile", 13812341234L);
        input.put("idCardNo", 110101199001011234L);
        @SuppressWarnings("unchecked")
        Map<String, Object> sanitized = sanitizer.sanitizeMap(input);
        assertEquals("138****1234", sanitized.get("mobile"));
        assertEquals("138****1234", sanitized.get("customerMobile"));
        assertEquals("1101**********1234", sanitized.get("idCardNo"));
    }

    public record SampleRecord(String mobile, String[] phones) {
    }

    public static class SampleDto {
        private String telephone;

        public String getTelephone() {
            return telephone;
        }

        public void setTelephone(String telephone) {
            this.telephone = telephone;
        }
    }
}
