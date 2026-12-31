package com.cxl.ai.copilot.oauth.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.core.error.AiException;
import com.cxl.ai.copilot.core.principal.PrincipalContext;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class AgentJwtTokenCodec {

    public static final String ACTOR_AGENT = "AGENT";
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder BASE64_URL_DECODER = Base64.getUrlDecoder();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public record AgentTokenClaims(
            String jti,
            String tenantId,
            String userId,
            String audience,
            String act,
            String clientId,
            long grantId,
            List<String> scopes,
            Map<String, List<String>> resourceScopes,
            long issuedAtEpochSeconds,
            long expiresAtEpochSeconds,
            String issuer
    ) {
        public AgentTokenClaims {
            scopes = scopes == null ? List.of() : List.copyOf(scopes);
            Map<String, List<String>> copied = new LinkedHashMap<>();
            if (resourceScopes != null) {
                resourceScopes.forEach((key, value) ->
                        copied.put(key, value == null ? List.of() : List.copyOf(value)));
            }
            resourceScopes = Map.copyOf(copied);
            audience = audience == null || audience.isBlank()
                    ? PrincipalContext.DEFAULT_AUDIENCE : audience;
        }

        public boolean isExpired() {
            return expiresAtEpochSeconds <= Instant.now().getEpochSecond();
        }
    }

    private final byte[] secret;
    private final String issuer;
    private final long clockSkewSeconds;

    public AgentJwtTokenCodec(String secret) {
        this(secret, null, 0L);
    }

    public AgentJwtTokenCodec(String secret, String issuer, long clockSkewSeconds) {
        if (secret == null || secret.isBlank() || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("cxl.ai.oauth.jwt-secret must be at least 32 bytes");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.issuer = issuer == null || issuer.isBlank() ? null : issuer.trim();
        this.clockSkewSeconds = Math.max(0L, clockSkewSeconds);
    }

    public String issueAccessToken(String tenantId, String userId, String audience, String clientId,
                                   long grantId, List<String> scopes, Map<String, List<String>> resourceScopes,
                                   long ttlSeconds) {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "HS256");
        header.put("typ", "JWT");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jti", UUID.randomUUID().toString());
        payload.put("tid", tenantId);
        payload.put("sub", userId);
        payload.put("aud", audience == null || audience.isBlank()
                ? PrincipalContext.DEFAULT_AUDIENCE : audience);
        payload.put("act", ACTOR_AGENT);
        payload.put("cid", clientId);
        payload.put("gid", grantId);
        payload.put("scopes", scopes == null ? List.of() : List.copyOf(scopes));
        payload.put("resourceScopes", resourceScopes == null ? Map.of() : resourceScopes);
        if (issuer != null) {
            payload.put("iss", issuer);
        }
        payload.put("iat", now);
        payload.put("exp", now + Math.max(1, ttlSeconds));
        try {
            String headerPart = BASE64_URL.encodeToString(MAPPER.writeValueAsBytes(header));
            String payloadPart = BASE64_URL.encodeToString(MAPPER.writeValueAsBytes(payload));
            String signingInput = headerPart + "." + payloadPart;
            String signature = BASE64_URL.encodeToString(
                    hmacSha256(signingInput.getBytes(StandardCharsets.UTF_8)));
            return signingInput + "." + signature;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign Agent JWT", ex);
        }
    }

    public AgentTokenClaims parseAndVerify(String token) {
        if (token == null || token.isBlank()) {
            throw AiException.unauthorized("Invalid token");
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw AiException.unauthorized("Invalid token");
        }
        try {
            String signingInput = parts[0] + "." + parts[1];
            byte[] expected = hmacSha256(signingInput.getBytes(StandardCharsets.UTF_8));
            byte[] actual = BASE64_URL_DECODER.decode(parts[2]);
            if (!MessageDigest.isEqual(expected, actual)) {
                throw AiException.unauthorized("Invalid token signature");
            }
            JsonNode header = MAPPER.readTree(BASE64_URL_DECODER.decode(parts[0]));
            if (!"HS256".equals(header.path("alg").asText())) {
                throw AiException.unauthorized("Unsupported token algorithm");
            }
            JsonNode payload = MAPPER.readTree(BASE64_URL_DECODER.decode(parts[1]));
            String jti = payload.path("jti").asText();
            String tenantId = payload.path("tid").asText();
            String userId = payload.path("sub").asText();
            String audience = payload.path("aud").asText();
            String act = payload.path("act").asText();
            String clientId = payload.path("cid").asText();
            long grantId = payload.path("gid").asLong();
            List<String> scopes = readStringList(payload.path("scopes"));
            Map<String, List<String>> resourceScopes = readMap(payload.path("resourceScopes"));
            long issuedAt = payload.path("iat").asLong();
            long expiresAt = payload.path("exp").asLong();
            String tokenIssuer = payload.path("iss").asText("");
            if (issuer != null && !issuer.equals(tokenIssuer)) {
                throw AiException.unauthorized("Invalid token issuer");
            }
            if (jti.isBlank() || tenantId.isBlank() || userId.isBlank() || !ACTOR_AGENT.equals(act)
                    || clientId.isBlank() || grantId <= 0 || expiresAt <= 0) {
                throw AiException.unauthorized("Invalid token claims");
            }
            AgentTokenClaims claims = new AgentTokenClaims(jti, tenantId, userId, audience, act,
                    clientId, grantId, scopes, resourceScopes, issuedAt, expiresAt, tokenIssuer);
            if (expiresAt <= Instant.now().getEpochSecond() - clockSkewSeconds) {
                throw AiException.unauthorized("Token expired");
            }
            return claims;
        } catch (AiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw AiException.unauthorized("Invalid token");
        }
    }

    private List<String> readStringList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (JsonNode item : node) {
            values.add(item.asText());
        }
        return List.copyOf(values);
    }

    private Map<String, List<String>> readMap(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        Map<String, List<String>> values = new LinkedHashMap<>();
        node.fields().forEachRemaining(entry ->
                values.put(entry.getKey(), readStringList(entry.getValue())));
        return Map.copyOf(values);
    }

    private byte[] hmacSha256(byte[] data) throws Exception {
        Mac mac = Mac.getInstance(HMAC_ALGORITHM);
        mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
        return mac.doFinal(data);
    }
}
