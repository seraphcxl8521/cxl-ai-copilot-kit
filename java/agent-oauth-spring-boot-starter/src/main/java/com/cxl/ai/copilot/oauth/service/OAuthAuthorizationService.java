package com.cxl.ai.copilot.oauth.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.core.error.AiException;
import com.cxl.ai.copilot.core.principal.PrincipalContext;
import com.cxl.ai.copilot.core.security.EphemeralStateStore;
import com.cxl.ai.copilot.core.support.IdGenerator;
import com.cxl.ai.copilot.oauth.autoconfigure.AgentOAuthProperties;
import com.cxl.ai.copilot.oauth.model.OAuthClient;
import com.cxl.ai.copilot.oauth.model.OAuthGrant;
import com.cxl.ai.copilot.oauth.model.OAuthModels;
import com.cxl.ai.copilot.oauth.scope.ResourceScopeCatalogProvider;
import com.cxl.ai.copilot.oauth.scope.WorkspaceMetaProvider;
import com.cxl.ai.copilot.oauth.security.AgentJwtTokenCodec;
import com.cxl.ai.copilot.oauth.store.OAuthClientStore;
import com.cxl.ai.copilot.oauth.store.OAuthGrantStore;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class OAuthAuthorizationService {

    public static final String AUTHORIZATION_CODE_GRANT = "authorization_code";
    public static final String REFRESH_TOKEN_GRANT = "refresh_token";
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_REVOKED = "REVOKED";
    public static final Duration AUTH_CODE_TTL = Duration.ofSeconds(60);
    private static final String AUTH_CODE_PREFIX = "oauth:code:";
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern LOOPBACK_PORT_WILDCARD = Pattern.compile(
            "^http://(localhost|127\\.0\\.0\\.1):\\*(/[^?#]*)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern WILDCARD_URI_PARTS = Pattern.compile(
            "^([a-zA-Z][a-zA-Z0-9+.-]*)://([^/?#]+)([^?#]*)(\\?[^#]*)?$");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    public static class OAuthException extends RuntimeException {
        private final String error;

        public OAuthException(String error, String message) {
            super(message);
            this.error = error;
        }

        public String error() {
            return error;
        }
    }

    public record TokenResponse(
            String accessToken,
            String tokenType,
            long expiresIn,
            String refreshToken,
            String scope
    ) {
    }

    private record AuthCodePayload(
            String tenantId,
            String userId,
            String audience,
            String clientId,
            String redirectUri,
            String codeChallenge,
            List<String> scopes,
            Map<String, List<String>> resourceScopes
    ) {
    }

    private final AgentOAuthProperties properties;
    private final OAuthClientStore clientStore;
    private final OAuthGrantStore grantStore;
    private final EphemeralStateStore stateStore;
    private final ResourceScopeCatalogProvider scopeCatalog;
    private final WorkspaceMetaProvider workspaceMetaProvider;
    private final AgentJwtTokenCodec tokenCodec;
    private final IdGenerator idGenerator;
    private final ObjectMapper objectMapper;

    public OAuthAuthorizationService(AgentOAuthProperties properties,
                                     OAuthClientStore clientStore,
                                     OAuthGrantStore grantStore,
                                     EphemeralStateStore stateStore,
                                     ResourceScopeCatalogProvider scopeCatalog,
                                     WorkspaceMetaProvider workspaceMetaProvider,
                                     AgentJwtTokenCodec tokenCodec,
                                     IdGenerator idGenerator,
                                     ObjectMapper objectMapper) {
        this.properties = properties;
        this.clientStore = clientStore;
        this.grantStore = grantStore;
        this.stateStore = stateStore;
        this.scopeCatalog = scopeCatalog;
        this.workspaceMetaProvider = workspaceMetaProvider;
        this.tokenCodec = tokenCodec;
        this.idGenerator = idGenerator;
        this.objectMapper = objectMapper;
    }

    public String authorizeRedirectUrl(OAuthModels.AuthorizeRequest request) {
        return authorizeRedirectUrl(request, null);
    }

    public String authorizeRedirectUrl(OAuthModels.AuthorizeRequest request, String rawQuery) {
        validateAuthorizeRequest(request);
        String consentPath = properties.getConsentPath() == null || properties.getConsentPath().isBlank()
                ? "/oauth/consent" : properties.getConsentPath().trim();
        if (!consentPath.startsWith("/")) {
            consentPath = "/" + consentPath;
        }
        if (rawQuery != null && !rawQuery.isBlank()) {
            return consentPath + "?" + rawQuery;
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put("response_type", request.responseType().trim());
        params.put("client_id", request.clientId().trim());
        params.put("redirect_uri", request.redirectUri().trim());
        if (request.scope() != null && !request.scope().isBlank()) {
            params.put("scope", request.scope().trim());
        }
        if (request.state() != null) {
            params.put("state", request.state());
        }
        params.put("code_challenge", request.codeChallenge().trim());
        params.put("code_challenge_method", request.codeChallengeMethod().trim());
        return consentPath + "?" + encodeParams(params);
    }

    public OAuthModels.ConsentContext consentContext(PrincipalContext principal, String clientId,
                                                      String redirectUri, String scope, String state) {
        if (principal == null) {
            throw AiException.unauthorized("Unauthenticated principal");
        }
        OAuthClient client = requireActiveClient(clientId);
        requireClientBelongsToTenant(client, principal.tenantId());
        validateRedirectUri(client, redirectUri);
        List<String> scopes = validateRequestedScope(scope);
        validateClientAllowsScopes(client, scopes);
        Map<String, List<ResourceScopeCatalogProvider.ResourceScopeOption>> available =
                copyOptions(scopeCatalog.availableScopes(principal));
        Map<String, List<String>> defaultScopes = copyDefaults(scopeCatalog.defaultSelection(principal));
        WorkspaceMetaProvider.WorkspaceMeta meta = workspaceMetaProvider.workspace(principal);
        String workspaceName = meta == null || meta.workspaceName() == null || meta.workspaceName().isBlank()
                ? principal.tenantId() : meta.workspaceName();
        Map<String, List<OAuthModels.ResourceScopeOption>> options = new LinkedHashMap<>();
        available.forEach((dimension, list) -> options.put(dimension, list.stream()
                .map(option -> new OAuthModels.ResourceScopeOption(
                        option.dimension(), option.value(), option.label()))
                .toList()));
        return new OAuthModels.ConsentContext(client.clientId(), client.clientName(),
                workspaceName, scopes, Collections.unmodifiableMap(options), defaultScopes, state, redirectUri);
    }

    public OAuthModels.AuthorizeDecisionResponse decide(PrincipalContext principal,
                                                        OAuthModels.AuthorizeDecisionRequest request) {
        if (principal == null) {
            throw AiException.unauthorized("Unauthenticated principal");
        }
        if (request == null) {
            throw AiException.badRequest("Authorize decision request is required");
        }
        OAuthClient client = requireActiveClient(request.clientId());
        requireClientBelongsToTenant(client, principal.tenantId());
        validateRedirectUri(client, request.redirectUri());
        if (!request.approved()) {
            String redirectUrl = appendQuery(request.redirectUri(), Map.of(
                    "error", "access_denied",
                    "error_description", "User denied the authorization request",
                    "state", request.state() == null ? "" : request.state()));
            return new OAuthModels.AuthorizeDecisionResponse(false, redirectUrl, null,
                    request.state(), "access_denied", "User denied the authorization request");
        }
        validateCodeChallenge(request.codeChallenge(), request.codeChallengeMethod());
        List<String> scopes = validateRequestedScope(request.scope());
        validateClientAllowsScopes(client, scopes);
        Map<String, List<String>> resourceScopes = validateResourceScopes(principal, request.resourceScopes());
        String code = randomToken(32);
        AuthCodePayload payload = new AuthCodePayload(
                principal.tenantId(),
                principal.userId(),
                principal.audience(),
                client.clientId(),
                request.redirectUri().trim(),
                request.codeChallenge().trim(),
                scopes,
                resourceScopes
        );
        stateStore.put(AUTH_CODE_PREFIX + code, writeJson(payload), AUTH_CODE_TTL);
        String redirectUrl = appendQuery(request.redirectUri(), Map.of(
                "code", code,
                "state", request.state() == null ? "" : request.state()));
        return new OAuthModels.AuthorizeDecisionResponse(true, redirectUrl, code,
                request.state(), null, null);
    }

    public TokenResponse token(Map<String, String> params) {
        String grantType = value(params, "grant_type");
        if (AUTHORIZATION_CODE_GRANT.equals(grantType)) {
            return exchangeAuthorizationCode(params);
        }
        if (REFRESH_TOKEN_GRANT.equals(grantType)) {
            return rotateRefreshToken(params);
        }
        throw new OAuthException("unsupported_grant_type", "Unsupported grant_type");
    }

    public void revoke(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        String trimmed = token.trim();
        if (isJwt(trimmed)) {
            try {
                AgentJwtTokenCodec.AgentTokenClaims claims = tokenCodec.parseAndVerify(trimmed);
                grantStore.findById(claims.tenantId(), claims.grantId()).ifPresent(grant -> {
                    if (!STATUS_REVOKED.equals(grant.status())) {
                        grantStore.markRevoked(grant.tenantId(), grant.id(), LocalDateTime.now());
                    }
                });
            } catch (RuntimeException ignored) {
                // RFC 7009: invalid or already expired tokens still return 200.
            }
            return;
        }
        String hash = sha256Hex(trimmed);
        grantStore.findByRefreshTokenHash(hash).ifPresent(grant -> {
            if (!STATUS_REVOKED.equals(grant.status())) {
                grantStore.markRevoked(grant.tenantId(), grant.id(), LocalDateTime.now());
            }
        });
    }

    public List<OAuthModels.GrantView> listGrants(PrincipalContext principal) {
        if (principal == null) {
            throw AiException.unauthorized("Unauthenticated principal");
        }
        List<OAuthGrant> grants = grantStore.listByOwner(principal.tenantId(), principal.userId());
        Set<String> clientIds = grants.stream()
                .map(OAuthGrant::clientId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<String, String> clientNames = new LinkedHashMap<>();
        for (OAuthClient client : clientStore.findByClientIds(clientIds)) {
            clientNames.put(client.clientId(), client.clientName());
        }
        List<OAuthModels.GrantView> views = new ArrayList<>();
        for (OAuthGrant grant : grants) {
            views.add(toGrantView(grant, clientNames.get(grant.clientId())));
        }
        return List.copyOf(views);
    }

    public OAuthModels.GrantView revokeGrant(PrincipalContext principal, long grantId) {
        if (principal == null) {
            throw AiException.unauthorized("Unauthenticated principal");
        }
        OAuthGrant grant = grantStore.findById(principal.tenantId(), grantId)
                .orElseThrow(() -> AiException.notFound("Agent grant not found"));
        boolean owner = Objects.equals(grant.userId(), principal.userId());
        if (!owner && !principal.hasAuthority(properties.getAdminAuthority())) {
            throw AiException.forbidden("Only the grant owner or administrator can revoke this grant");
        }
        String clientName = clientStore.findByClientId(grant.clientId())
                .map(OAuthClient::clientName)
                .orElse(grant.clientId());
        if (!STATUS_REVOKED.equals(grant.status())) {
            LocalDateTime now = LocalDateTime.now();
            grantStore.markRevoked(grant.tenantId(), grant.id(), now);
            grant = new OAuthGrant(grant.id(), grant.tenantId(), grant.userId(), grant.clientId(),
                    grant.scopes(), grant.resourceScopes(), grant.refreshTokenHash(), STATUS_REVOKED,
                    grant.expiresAt(), grant.lastUsedAt(), now, grant.extraJson(),
                    grant.createdAt(), now);
        }
        return toGrantView(grant, clientName);
    }

    private OAuthModels.GrantView toGrantView(OAuthGrant grant, String clientName) {
        return new OAuthModels.GrantView(
                grant.id() == null ? 0L : grant.id(),
                grant.clientId(),
                clientName == null ? grant.clientId() : clientName,
                grant.scopes(),
                grant.resourceScopes(),
                grant.status(),
                format(grant.createdAt()),
                format(grant.lastUsedAt()),
                format(grant.revokedAt()),
                format(grant.expiresAt()));
    }

    private TokenResponse exchangeAuthorizationCode(Map<String, String> params) {
        String code = value(params, "code");
        String clientId = value(params, "client_id");
        String redirectUri = value(params, "redirect_uri");
        String codeVerifier = value(params, "code_verifier");
        if (code == null || code.isBlank()) {
            throw new OAuthException("invalid_grant", "code is required");
        }
        if (codeVerifier == null || codeVerifier.isBlank()) {
            throw new OAuthException("invalid_grant", "code_verifier is required");
        }
        String raw = stateStore.consume(AUTH_CODE_PREFIX + code).orElse(null);
        if (raw == null) {
            throw new OAuthException("invalid_grant", "Authorization code is invalid or expired");
        }
        AuthCodePayload payload = readAuthCode(raw);
        if (!Objects.equals(payload.clientId(), clientId)
                || !Objects.equals(payload.redirectUri(), redirectUri)) {
            throw new OAuthException("invalid_grant", "client_id or redirect_uri mismatch");
        }
        if (!MessageDigest.isEqual(
                s256(codeVerifier).getBytes(StandardCharsets.UTF_8),
                payload.codeChallenge().getBytes(StandardCharsets.UTF_8))) {
            throw new OAuthException("invalid_grant", "PKCE code_verifier does not match code_challenge");
        }
        try {
            OAuthClient client = requireActiveClient(payload.clientId());
            requireClientBelongsToTenant(client, payload.tenantId());
            validateRedirectUri(client, payload.redirectUri());
        } catch (AiException ex) {
            throw new OAuthException("invalid_grant", ex.getMessage());
        }
        LocalDateTime now = LocalDateTime.now();
        long grantId = idGenerator.nextId();
        String refreshToken = refreshToken(grantId);
        OAuthGrant grant = new OAuthGrant(
                grantId,
                payload.tenantId(),
                payload.userId(),
                payload.clientId(),
                payload.scopes(),
                payload.resourceScopes(),
                sha256Hex(refreshToken),
                STATUS_ACTIVE,
                now.plusSeconds(properties.getRefreshTokenTtlSeconds()),
                now,
                null,
                audienceExtra(payload.audience()),
                now,
                now
        );
        grantStore.save(grant);
        return issueTokens(grant.tenantId(), grant.userId(), payload.audience(), grant.clientId(),
                grant.id(), payload.scopes(), payload.resourceScopes(), refreshToken);
    }

    private TokenResponse rotateRefreshToken(Map<String, String> params) {
        String refreshToken = value(params, "refresh_token");
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new OAuthException("invalid_grant", "refresh_token is required");
        }
        String hash = sha256Hex(refreshToken);
        OAuthGrant grant = grantStore.findByRefreshTokenHash(hash).orElse(null);
        if (grant == null) {
            throw new OAuthException("invalid_grant", "Refresh token is invalid or already rotated");
        }
        LocalDateTime now = LocalDateTime.now();
        if (!STATUS_ACTIVE.equals(grant.status()) || grant.revokedAt() != null
                || (grant.expiresAt() != null && !grant.expiresAt().isAfter(now))) {
            throw new OAuthException("invalid_grant", "Refresh token is revoked or expired");
        }
        String clientId = value(params, "client_id");
        if (clientId != null && !clientId.isBlank() && !clientId.equals(grant.clientId())) {
            throw new OAuthException("invalid_grant", "client_id mismatch");
        }
        String nextRefreshToken = refreshToken(grant.id());
        String nextHash = sha256Hex(nextRefreshToken);
        LocalDateTime newExpiresAt = now.plusSeconds(properties.getRefreshTokenTtlSeconds());
        boolean rotated = grantStore.rotateRefreshToken(
                grant.tenantId(), grant.id(), hash, nextHash, now, newExpiresAt);
        if (!rotated) {
            throw new OAuthException("invalid_grant", "Refresh token has already been used");
        }
        return issueTokens(grant.tenantId(), grant.userId(),
                readAudience(grant.extraJson()), grant.clientId(), grant.id(),
                grant.scopes(), grant.resourceScopes(), nextRefreshToken);
    }

    private TokenResponse issueTokens(String tenantId, String userId, String audience, String clientId,
                                      long grantId, List<String> scopes,
                                      Map<String, List<String>> resourceScopes, String refreshToken) {
        long ttlSeconds = Math.max(1, properties.getAccessTokenTtlSeconds());
        String accessToken = tokenCodec.issueAccessToken(tenantId, userId, audience, clientId,
                grantId, scopes, resourceScopes, ttlSeconds);
        return new TokenResponse(accessToken, "Bearer", ttlSeconds, refreshToken,
                String.join(" ", scopes));
    }

    private String audienceExtra(String audience) {
        try {
            return objectMapper.writeValueAsString(Map.of(
                    "audience", audience == null || audience.isBlank()
                            ? PrincipalContext.DEFAULT_AUDIENCE : audience));
        } catch (Exception ex) {
            return null;
        }
    }

    private String readAudience(String extraJson) {
        if (extraJson == null || extraJson.isBlank()) {
            return PrincipalContext.DEFAULT_AUDIENCE;
        }
        try {
            String audience = objectMapper.readTree(extraJson).path("audience").asText("");
            return audience.isBlank() ? PrincipalContext.DEFAULT_AUDIENCE : audience;
        } catch (Exception ex) {
            return PrincipalContext.DEFAULT_AUDIENCE;
        }
    }

    private void validateAuthorizeRequest(OAuthModels.AuthorizeRequest request) {
        if (request == null) {
            throw AiException.badRequest("Authorize request is required");
        }
        if (!"code".equals(trim(request.responseType()))) {
            throw AiException.badRequest("response_type must be code");
        }
        OAuthClient client = requireActiveClient(request.clientId());
        validateRedirectUri(client, request.redirectUri());
        validateCodeChallenge(request.codeChallenge(), request.codeChallengeMethod());
        List<String> scopes = validateRequestedScope(request.scope());
        validateClientAllowsScopes(client, scopes);
    }

    private OAuthClient requireActiveClient(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            throw AiException.badRequest("client_id is required");
        }
        OAuthClient client = clientStore.findByClientId(clientId.trim())
                .orElseThrow(() -> AiException.badRequest("Unknown or inactive client_id"));
        if (!STATUS_ACTIVE.equals(client.status())) {
            throw AiException.badRequest("Unknown or inactive client_id");
        }
        return client;
    }

    private void validateRedirectUri(OAuthClient client, String redirectUri) {
        if (redirectUri == null || redirectUri.isBlank()) {
            throw AiException.badRequest("redirect_uri is required");
        }
        String candidate = redirectUri.trim();
        URI uri;
        try {
            uri = new URI(candidate);
        } catch (Exception ex) {
            throw AiException.badRequest("redirect_uri is not a valid URI");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost();
        if (host == null || host.isBlank() || uri.getRawUserInfo() != null
                || uri.getRawFragment() != null || !List.of("http", "https").contains(scheme)) {
            throw AiException.badRequest("redirect_uri is not allowed");
        }
        for (String pattern : client.redirectUris()) {
            if (redirectMatches(pattern, candidate, uri)) {
                return;
            }
        }
        throw AiException.badRequest("redirect_uri is not allowed for this client");
    }

    private boolean redirectMatches(String pattern, String candidate, URI candidateUri) {
        if (pattern == null || pattern.isBlank()) {
            return false;
        }
        String allowed = pattern.trim();
        if (allowed.equals(candidate)) {
            return true;
        }
        Matcher wildcard = LOOPBACK_PORT_WILDCARD.matcher(allowed);
        if (wildcard.matches()) {
            String expectedHost = wildcard.group(1).toLowerCase(Locale.ROOT);
            String expectedPath = wildcard.group(2) == null ? "" : wildcard.group(2);
            String candidateHost = candidateUri.getScheme() + "://" + candidateUri.getHost();
            String candidatePath = candidateUri.getRawPath() == null ? "" : candidateUri.getRawPath();
            return ("http://" + expectedHost).equalsIgnoreCase(candidateHost)
                    && candidateUri.getPort() >= 0
                    && (expectedPath.isEmpty() || expectedPath.equals(candidatePath));
        }
        if (allowed.contains("*")) {
            return wildcardRedirectMatches(allowed, candidateUri);
        }
        return false;
    }

    private boolean wildcardRedirectMatches(String pattern, URI candidateUri) {
        Matcher parts = WILDCARD_URI_PARTS.matcher(pattern);
        if (!parts.matches()) {
            return false;
        }
        String scheme = parts.group(1);
        String authority = parts.group(2);
        String path = parts.group(3);
        String query = parts.group(4);
        if (candidateUri.getHost() == null || authority.contains("@")) {
            return false;
        }
        String patternHost = authority;
        int colon = authority.lastIndexOf(':');
        int expectedPort = -1;
        if (colon >= 0) {
            patternHost = authority.substring(0, colon);
            try {
                expectedPort = Integer.parseInt(authority.substring(colon + 1));
            } catch (NumberFormatException ex) {
                return false;
            }
        }
        if (!equalsIgnoreCase(scheme, candidateUri.getScheme())
                || !hostMatches(patternHost, candidateUri.getHost())) {
            return false;
        }
        if (expectedPort >= 0 && expectedPort != candidateUri.getPort()) {
            return false;
        }
        if (path != null && !path.isEmpty()) {
            String candidatePath = candidateUri.getRawPath() == null ? "" : candidateUri.getRawPath();
            if (!globMatches(path, candidatePath)) {
                return false;
            }
        }
        if (query != null && !query.isEmpty()) {
            String expectedQuery = query.startsWith("?") ? query.substring(1) : query;
            String candidateQuery = candidateUri.getRawQuery() == null ? "" : candidateUri.getRawQuery();
            if (!globMatches(expectedQuery, candidateQuery)) {
                return false;
            }
        }
        return candidateUri.getRawFragment() == null;
    }

    private boolean hostMatches(String patternHost, String candidateHost) {
        String expected = patternHost.toLowerCase(Locale.ROOT);
        String actual = candidateHost.toLowerCase(Locale.ROOT);
        if (!expected.contains("*")) {
            return expected.equals(actual);
        }
        if (!expected.startsWith("*.")) {
            return globMatches(expected, actual);
        }
        String suffix = expected.substring(1);
        return actual.endsWith(suffix) && actual.length() > suffix.length()
                && !actual.equals(suffix.substring(1));
    }

    private boolean globMatches(String pattern, String value) {
        StringBuilder regex = new StringBuilder("^");
        StringBuilder literal = new StringBuilder();
        for (int i = 0; i < pattern.length(); i += 1) {
            char ch = pattern.charAt(i);
            if (ch == '*') {
                if (!literal.isEmpty()) {
                    regex.append(Pattern.quote(literal.toString()));
                    literal.setLength(0);
                }
                regex.append(".*");
            } else {
                literal.append(ch);
            }
        }
        if (!literal.isEmpty()) {
            regex.append(Pattern.quote(literal.toString()));
        }
        regex.append('$');
        return Pattern.compile(regex.toString()).matcher(value).matches();
    }

    private boolean equalsIgnoreCase(String left, String right) {
        return left != null && right != null && left.equalsIgnoreCase(right);
    }

    private void validateCodeChallenge(String codeChallenge, String codeChallengeMethod) {
        if (codeChallenge == null || codeChallenge.isBlank()) {
            throw AiException.badRequest("code_challenge is required");
        }
        if (!"S256".equals(trim(codeChallengeMethod))) {
            throw AiException.badRequest("code_challenge_method must be S256");
        }
    }

    private List<String> validateRequestedScope(String scope) {
        if (scope == null || scope.isBlank()) {
            return List.of(properties.effectiveRequiredScope());
        }
        List<String> parts = splitScopes(scope);
        Set<String> allowed = new LinkedHashSet<>(properties.getAllowedScopes());
        if (parts.isEmpty() || parts.stream().anyMatch(part -> !allowed.contains(part))) {
            throw AiException.badRequest("Requested scope is not allowed");
        }
        return List.copyOf(new LinkedHashSet<>(parts));
    }

    private void validateClientAllowsScopes(OAuthClient client, List<String> scopes) {
        Set<String> allowed = new LinkedHashSet<>(client.allowedScopes());
        if (!allowed.containsAll(scopes)) {
            throw AiException.badRequest("Requested scope is not allowed for this client");
        }
    }

    private Map<String, List<String>> validateResourceScopes(PrincipalContext principal,
                                                             Map<String, List<String>> requested) {
        Map<String, List<ResourceScopeCatalogProvider.ResourceScopeOption>> available =
                copyOptions(scopeCatalog.availableScopes(principal));
        if (available.isEmpty()) {
            if (requested == null || requested.isEmpty()) {
                return Map.of();
            }
            throw AiException.forbidden("Resource scope is outside the current user's permitted scope");
        }
        if (requested == null || requested.isEmpty()) {
            throw AiException.badRequest("At least one resource scope is required");
        }
        Map<String, List<String>> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : requested.entrySet()) {
            String dimension = entry.getKey();
            List<ResourceScopeCatalogProvider.ResourceScopeOption> options =
                    dimension == null ? null : available.get(dimension);
            if (options == null) {
                throw AiException.forbidden("Resource scope dimension is outside the permitted scope: " + dimension);
            }
            Set<String> permittedValues = options.stream()
                    .map(ResourceScopeCatalogProvider.ResourceScopeOption::value)
                    .collect(Collectors.toSet());
            LinkedHashSet<String> values = new LinkedHashSet<>();
            if (entry.getValue() != null) {
                for (String value : entry.getValue()) {
                    if (value == null || !permittedValues.contains(value)) {
                        throw AiException.forbidden(
                                "Requested resource scope is outside the current user's permitted scope");
                    }
                    values.add(value);
                }
            }
            if (values.isEmpty()) {
                throw AiException.badRequest("Resource scope dimension must not be empty: " + dimension);
            }
            normalized.put(dimension, List.copyOf(values));
        }
        return Collections.unmodifiableMap(normalized);
    }

    private Map<String, List<ResourceScopeCatalogProvider.ResourceScopeOption>> copyOptions(
            Map<String, List<ResourceScopeCatalogProvider.ResourceScopeOption>> available) {
        if (available == null || available.isEmpty()) {
            return Map.of();
        }
        Map<String, List<ResourceScopeCatalogProvider.ResourceScopeOption>> copy = new LinkedHashMap<>();
        available.forEach((key, value) -> copy.put(key, value == null ? List.of() : List.copyOf(value)));
        return copy;
    }

    private Map<String, List<String>> copyDefaults(Map<String, List<String>> defaults) {
        if (defaults == null || defaults.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> copy = new LinkedHashMap<>();
        defaults.forEach((key, value) -> copy.put(key, value == null ? List.of() : List.copyOf(value)));
        return Collections.unmodifiableMap(copy);
    }

    private void requireClientBelongsToTenant(OAuthClient client, String tenantId) {
        if (client.tenantId() != null && !client.tenantId().equals(tenantId)) {
            throw AiException.badRequest("client_id is not registered for this tenant");
        }
    }

    private AuthCodePayload readAuthCode(String raw) {
        try {
            return objectMapper.readValue(raw, AuthCodePayload.class);
        } catch (Exception ex) {
            throw new OAuthException("invalid_grant", "Authorization code payload is invalid");
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize OAuth payload", ex);
        }
    }

    private String appendQuery(String baseUrl, Map<String, String> params) {
        StringBuilder out = new StringBuilder(baseUrl);
        char separator = baseUrl.contains("?") ? '&' : '?';
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (entry.getValue() == null || entry.getValue().isEmpty()) {
                continue;
            }
            out.append(separator)
                    .append(encode(entry.getKey()))
                    .append('=')
                    .append(encode(entry.getValue()));
            separator = '&';
        }
        return out.toString();
    }

    private String encodeParams(Map<String, String> params) {
        return params.entrySet().stream()
                .filter(entry -> entry.getValue() != null && !entry.getValue().isEmpty())
                .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(Collectors.joining("&"));
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    public static Map<String, String> parseQueryString(String rawQuery) {
        Map<String, String> params = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int idx = pair.indexOf('=');
            String key = idx < 0 ? pair : pair.substring(0, idx);
            String value = idx < 0 ? "" : pair.substring(idx + 1);
            params.putIfAbsent(URLDecoder.decode(key, StandardCharsets.UTF_8),
                    URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return params;
    }

    private String value(Map<String, String> params, String key) {
        if (params == null) {
            return null;
        }
        String value = params.get(key);
        return value == null ? null : value.trim();
    }

    private String trim(String value) {
        return value == null ? null : value.trim();
    }

    private boolean isJwt(String token) {
        return token.split("\\.").length == 3;
    }

    private List<String> splitScopes(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return List.of(raw.trim().split("\\s+"));
    }

    private String randomToken(int bytes) {
        byte[] buffer = new byte[bytes];
        SECURE_RANDOM.nextBytes(buffer);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buffer);
    }

    private String refreshToken(long grantId) {
        return grantId + "_" + randomToken(48);
    }

    private String s256(String codeVerifier) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(digest.digest(codeVerifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to compute PKCE challenge", ex);
        }
    }

    private String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to hash token", ex);
        }
    }

    private String format(LocalDateTime value) {
        return value == null ? null : TIME_FORMAT.format(value);
    }
}
