package com.cxl.ai.copilot.oauth.service;

import com.cxl.ai.copilot.core.error.AiException;
import com.cxl.ai.copilot.core.support.IdGenerator;
import com.cxl.ai.copilot.oauth.autoconfigure.AgentOAuthProperties;
import com.cxl.ai.copilot.oauth.model.OAuthClient;
import com.cxl.ai.copilot.oauth.model.OAuthModels;
import com.cxl.ai.copilot.oauth.store.OAuthClientStore;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class OAuthDcrService {

    private static final List<String> DEFAULT_GRANT_TYPES = List.of(
            "authorization_code", "refresh_token");
    private static final List<String> DEFAULT_RESPONSE_TYPES = List.of("code");
    private static final String DEFAULT_AUTH_METHOD = "none";

    private final AgentOAuthProperties properties;
    private final OAuthClientStore clientStore;
    private final IdGenerator idGenerator;

    public OAuthDcrService(AgentOAuthProperties properties, OAuthClientStore clientStore,
                           IdGenerator idGenerator) {
        this.properties = properties;
        this.clientStore = clientStore;
        this.idGenerator = idGenerator;
    }

    public static class DcrException extends RuntimeException {
        private final String error;

        public DcrException(String error, String message) {
            super(message);
            this.error = error;
        }

        public String error() {
            return error;
        }
    }

    public OAuthModels.DcrResponse register(Map<String, Object> body) {
        return register(parse(body));
    }

    public OAuthModels.DcrResponse register(OAuthModels.DcrRequest request) {
        if (!properties.isEnabled() || !properties.isDcrEnabled()) {
            throw AiException.forbidden("Dynamic client registration is disabled");
        }
        List<String> redirectUris = validateRedirectUris(request.redirectUris());
        List<String> scopes = validateScope(request.scope());
        String scope = String.join(" ", scopes);
        List<String> grantTypes = validateGrantTypes(request.grantTypes());
        List<String> responseTypes = validateResponseTypes(request.responseTypes());
        String authMethod = validateAuthMethod(request.tokenEndpointAuthMethod());
        String clientName = request.clientName() == null || request.clientName().isBlank()
                ? "DCR Client" : request.clientName().trim();
        if (clientName.length() > 128) {
            clientName = clientName.substring(0, 128);
        }
        LocalDateTime now = LocalDateTime.now();
        String clientId = "dcr_" + idGenerator.nextId();
        OAuthClient client = new OAuthClient(
                idGenerator.nextId(),
                null,
                clientId,
                clientName,
                redirectUris,
                scopes,
                true,
                "ACTIVE",
                null,
                now,
                now
        );
        clientStore.save(client);
        return new OAuthModels.DcrResponse(clientId, clientName, redirectUris, grantTypes,
                responseTypes, authMethod, scope);
    }

    public OAuthModels.DcrRequest parse(Map<String, Object> body) {
        Map<String, Object> source = body == null ? Map.of() : body;
        return new OAuthModels.DcrRequest(
                stringValue(source, "clientName", "client_name"),
                stringList(source, "redirectUris", "redirect_uris"),
                stringList(source, "grantTypes", "grant_types"),
                stringList(source, "responseTypes", "response_types"),
                stringValue(source, "tokenEndpointAuthMethod", "token_endpoint_auth_method"),
                stringValue(source, "scope"));
    }

    private String stringValue(Map<String, Object> body, String... keys) {
        for (String key : keys) {
            Object value = body.get(key);
            if (value != null) {
                return String.valueOf(value);
            }
        }
        return null;
    }

    private List<String> stringList(Map<String, Object> body, String... keys) {
        for (String key : keys) {
            Object value = body.get(key);
            if (value == null) {
                continue;
            }
            if (!(value instanceof List<?> list)) {
                throw new DcrException("invalid_client_metadata", key + " must be an array");
            }
            List<String> result = new ArrayList<>();
            for (Object item : list) {
                result.add(item == null ? null : String.valueOf(item));
            }
            return result;
        }
        return null;
    }

    private List<String> validateRedirectUris(List<String> redirectUris) {
        if (redirectUris == null || redirectUris.isEmpty()) {
            throw invalidRedirectUri("redirect_uris must not be empty");
        }
        Set<String> allowedHosts = new LinkedHashSet<>();
        for (String host : properties.getAllowedRedirectHosts()) {
            if (host != null && !host.isBlank()) {
                allowedHosts.add(host.trim().toLowerCase(Locale.ROOT));
            }
        }
        List<String> result = new ArrayList<>();
        for (String raw : redirectUris) {
            if (raw == null || raw.isBlank()) {
                throw invalidRedirectUri("redirect_uri must not be blank");
            }
            String value = raw.trim();
            URI uri;
            try {
                uri = new URI(value);
            } catch (Exception ex) {
                throw invalidRedirectUri("redirect_uri is not a valid URI");
            }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost();
            if (host == null || host.isBlank() || uri.getRawUserInfo() != null
                    || uri.getRawFragment() != null) {
                throw invalidRedirectUri("redirect_uri must be an absolute URI without userinfo or fragment");
            }
            boolean local = "http".equals(scheme)
                    && ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host));
            boolean whitelisted = "https".equals(scheme)
                    && allowedHosts.contains(host.toLowerCase(Locale.ROOT));
            if (!local && !whitelisted) {
                throw invalidRedirectUri("redirect_uri host is not allowed");
            }
            result.add(value);
        }
        return result;
    }

    private DcrException invalidRedirectUri(String message) {
        return new DcrException("invalid_redirect_uri", message);
    }

    private List<String> validateScope(String scope) {
        if (scope == null || scope.isBlank()) {
            return List.of(properties.effectiveRequiredScope());
        }
        Set<String> allowed = new LinkedHashSet<>(properties.getAllowedScopes());
        List<String> result = new ArrayList<>();
        for (String part : scope.trim().split("\\s+")) {
            if (!allowed.contains(part)) {
                throw new DcrException("invalid_scope", "Requested scope is not allowed");
            }
            if (!result.contains(part)) {
                result.add(part);
            }
        }
        if (result.isEmpty()) {
            return List.of(properties.effectiveRequiredScope());
        }
        return List.copyOf(result);
    }

    private List<String> validateGrantTypes(List<String> grantTypes) {
        if (grantTypes == null || grantTypes.isEmpty()) {
            return DEFAULT_GRANT_TYPES;
        }
        Set<String> requested = new LinkedHashSet<>(grantTypes);
        if (!DEFAULT_GRANT_TYPES.containsAll(requested)) {
            throw new DcrException("invalid_client_metadata", "Unsupported grant_types");
        }
        return List.copyOf(requested);
    }

    private List<String> validateResponseTypes(List<String> responseTypes) {
        if (responseTypes == null || responseTypes.isEmpty()) {
            return DEFAULT_RESPONSE_TYPES;
        }
        if (responseTypes.size() != 1 || !"code".equals(responseTypes.get(0))) {
            throw new DcrException("invalid_client_metadata", "Unsupported response_types");
        }
        return DEFAULT_RESPONSE_TYPES;
    }

    private String validateAuthMethod(String authMethod) {
        if (authMethod == null || authMethod.isBlank()) {
            return DEFAULT_AUTH_METHOD;
        }
        if (!DEFAULT_AUTH_METHOD.equals(authMethod.trim())) {
            throw new DcrException("invalid_client_metadata", "Only token_endpoint_auth_method=none is supported");
        }
        return DEFAULT_AUTH_METHOD;
    }
}
