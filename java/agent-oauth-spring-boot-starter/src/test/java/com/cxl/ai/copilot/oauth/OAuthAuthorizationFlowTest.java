package com.cxl.ai.copilot.oauth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.core.error.AiException;
import com.cxl.ai.copilot.core.principal.PrincipalContext;
import com.cxl.ai.copilot.core.security.InMemoryEphemeralStateStore;
import com.cxl.ai.copilot.core.support.DefaultIdGenerator;
import com.cxl.ai.copilot.oauth.autoconfigure.AgentOAuthProperties;
import com.cxl.ai.copilot.oauth.model.OAuthClient;
import com.cxl.ai.copilot.oauth.model.OAuthGrant;
import com.cxl.ai.copilot.oauth.model.OAuthModels;
import com.cxl.ai.copilot.oauth.scope.ResourceScopeCatalogProvider;
import com.cxl.ai.copilot.oauth.scope.WorkspaceMetaProvider;
import com.cxl.ai.copilot.oauth.security.AgentJwtTokenCodec;
import com.cxl.ai.copilot.oauth.service.OAuthAuthorizationService;
import com.cxl.ai.copilot.oauth.store.InMemoryOAuthClientStore;
import com.cxl.ai.copilot.oauth.store.InMemoryOAuthGrantStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OAuthAuthorizationFlowTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef-test-secret";
    private static final String CLIENT_ID = "demo-mcp-client";
    private static final String REDIRECT_URI = "http://127.0.0.1:9000/callback";
    private static final String VERIFIER = "test-code-verifier-0123456789-abcdefghijklmnopqrstuvwxyz";
    private static final String CHALLENGE = s256(VERIFIER);

    private final ObjectMapper objectMapper = new ObjectMapper();
    private InMemoryOAuthClientStore clientStore;
    private InMemoryOAuthGrantStore grantStore;
    private AgentJwtTokenCodec codec;
    private OAuthAuthorizationService service;
    private PrincipalContext principal;

    @BeforeEach
    void setUp() {
        clientStore = new InMemoryOAuthClientStore();
        grantStore = new InMemoryOAuthGrantStore();
        codec = new AgentJwtTokenCodec(SECRET);
        AgentOAuthProperties properties = new AgentOAuthProperties();
        properties.setAccessTokenTtlSeconds(3600);
        properties.setRefreshTokenTtlSeconds(2592000);
        properties.setAllowedScopes(List.of("agent:read"));
        properties.setJwtSecret(SECRET);

        LocalDateTime now = LocalDateTime.now();
        clientStore.save(new OAuthClient(
                1L, null, CLIENT_ID, "Demo MCP Client",
                List.of("http://127.0.0.1:*/callback", "http://localhost:*/callback"),
                List.of("agent:read"), false, "ACTIVE", null, now, now));

        ResourceScopeCatalogProvider catalog = principal -> Map.of(
                "region", List.of(
                        new ResourceScopeCatalogProvider.ResourceScopeOption("region", "r1", "区域一"),
                        new ResourceScopeCatalogProvider.ResourceScopeOption("region", "r2", "区域二")));
        WorkspaceMetaProvider workspace = principal -> new WorkspaceMetaProvider.WorkspaceMeta("测试工作区");
        service = new OAuthAuthorizationService(properties, clientStore, grantStore,
                new InMemoryEphemeralStateStore(), catalog, workspace, codec,
                new DefaultIdGenerator(), objectMapper);
        principal = new PrincipalContext("t1", "u1", "TENANT", Set.of("ADMIN"),
                Map.of("region", Set.of("r1", "r2")), false, PrincipalContext.ActorType.HUMAN);
    }

    @Test
    void authorizeRedirectsToConsentWithOriginalQuery() {
        String location = service.authorizeRedirectUrl(new OAuthModels.AuthorizeRequest(
                "code", CLIENT_ID, REDIRECT_URI, "agent:read", "state-1", CHALLENGE, "S256"));
        assertTrue(location.startsWith("/oauth/consent?"));
        Map<String, String> query = OAuthAuthorizationService.parseQueryString(
                location.substring(location.indexOf('?') + 1));
        assertEquals("code", query.get("response_type"));
        assertEquals(CLIENT_ID, query.get("client_id"));
        assertEquals(REDIRECT_URI, query.get("redirect_uri"));
        assertEquals("agent:read", query.get("scope"));
        assertEquals("state-1", query.get("state"));
        assertEquals(CHALLENGE, query.get("code_challenge"));
        assertEquals("S256", query.get("code_challenge_method"));
    }

    @Test
    void consentContextReturnsWorkspaceAndResourceScopeOptions() {
        OAuthModels.ConsentContext context = service.consentContext(
                principal, CLIENT_ID, REDIRECT_URI, "agent:read", "state-1");
        assertEquals("Demo MCP Client", context.clientName());
        assertEquals("测试工作区", context.workspaceName());
        assertEquals(List.of("agent:read"), context.scopes());
        assertEquals(2, context.resourceScopeOptions().get("region").size());
        assertEquals(List.of("r1", "r2"), context.defaultResourceScopes().get("region"));
        assertEquals("state-1", context.state());
    }

    @Test
    void authorizationCodeExchangeSucceedsWithValidPkceAndRejectsReplay() {
        OAuthModels.AuthorizeDecisionResponse decision = approve(Map.of("region", List.of("r1")));
        assertTrue(decision.approved());
        assertNotNull(decision.code());
        assertTrue(decision.redirectUrl().contains("code=" + decision.code()));
        assertTrue(decision.redirectUrl().contains("state=state-1"));

        OAuthAuthorizationService.TokenResponse tokens = service.token(codeParams(decision.code(), VERIFIER));
        assertEquals("Bearer", tokens.tokenType());
        assertEquals(3600L, tokens.expiresIn());
        assertEquals("agent:read", tokens.scope());
        assertNotNull(tokens.refreshToken());

        AgentJwtTokenCodec.AgentTokenClaims claims = codec.parseAndVerify(tokens.accessToken());
        assertEquals("t1", claims.tenantId());
        assertEquals("u1", claims.userId());
        assertEquals("TENANT", claims.audience());
        assertEquals("AGENT", claims.act());
        assertEquals(CLIENT_ID, claims.clientId());
        assertEquals(List.of("agent:read"), claims.scopes());
        assertEquals(List.of("r1"), claims.resourceScopes().get("region"));

        List<OAuthGrant> grants = grantStore.listByOwner("t1", "u1");
        assertEquals(1, grants.size());
        OAuthGrant saved = grants.get(0);
        assertEquals(64, saved.refreshTokenHash().length());
        assertFalse(saved.refreshTokenHash().equals(tokens.refreshToken()));

        assertThrows(OAuthAuthorizationService.OAuthException.class,
                () -> service.token(codeParams(decision.code(), VERIFIER)));
    }

    @Test
    void pkceMismatchIsRejectedAndConsumesAuthorizationCode() {
        OAuthModels.AuthorizeDecisionResponse decision = approve(Map.of("region", List.of("r1")));
        OAuthAuthorizationService.OAuthException mismatch = assertThrows(
                OAuthAuthorizationService.OAuthException.class,
                () -> service.token(codeParams(decision.code(), "wrong-verifier")));
        assertEquals("invalid_grant", mismatch.error());
        assertTrue(grantStore.listByOwner("t1", "u1").isEmpty());
        OAuthAuthorizationService.OAuthException replay = assertThrows(
                OAuthAuthorizationService.OAuthException.class,
                () -> service.token(codeParams(decision.code(), VERIFIER)));
        assertTrue(replay.getMessage().contains("invalid or expired"));
    }

    @Test
    void redirectUriMismatchIsRejected() {
        OAuthModels.AuthorizeDecisionResponse decision = approve(Map.of("region", List.of("r1")));
        Map<String, String> params = codeParams(decision.code(), VERIFIER);
        params.put("redirect_uri", "http://127.0.0.1:9000/other");
        OAuthAuthorizationService.OAuthException error = assertThrows(
                OAuthAuthorizationService.OAuthException.class, () -> service.token(params));
        assertTrue(error.getMessage().contains("mismatch"));
    }

    @Test
    void refreshTokenRotatesOnceAndOldTokenReplayIsRejected() {
        OAuthModels.AuthorizeDecisionResponse decision = approve(Map.of("region", List.of("r1", "r2")));
        OAuthAuthorizationService.TokenResponse first = service.token(codeParams(decision.code(), VERIFIER));
        String oldRefresh = first.refreshToken();

        OAuthAuthorizationService.TokenResponse rotated = service.token(Map.of(
                "grant_type", "refresh_token",
                "refresh_token", oldRefresh,
                "client_id", CLIENT_ID));
        assertFalse(rotated.refreshToken().equals(oldRefresh));
        AgentJwtTokenCodec.AgentTokenClaims claims = codec.parseAndVerify(rotated.accessToken());
        assertEquals(List.of("r1", "r2"), claims.resourceScopes().get("region"));

        OAuthAuthorizationService.OAuthException replay = assertThrows(
                OAuthAuthorizationService.OAuthException.class,
                () -> service.token(Map.of("grant_type", "refresh_token", "refresh_token", oldRefresh)));
        assertEquals("invalid_grant", replay.error());

        OAuthAuthorizationService.TokenResponse next = service.token(Map.of(
                "grant_type", "refresh_token",
                "refresh_token", rotated.refreshToken()));
        assertFalse(next.refreshToken().equals(rotated.refreshToken()));
    }

    @Test
    void revokeByRefreshTokenAccessTokenAndUnknownToken() {
        OAuthModels.AuthorizeDecisionResponse decision = approve(Map.of("region", List.of("r1")));
        OAuthAuthorizationService.TokenResponse tokens = service.token(codeParams(decision.code(), VERIFIER));
        service.revoke(tokens.refreshToken());
        OAuthGrant grant = grantStore.listByOwner("t1", "u1").get(0);
        assertEquals("REVOKED", grant.status());
        assertNotNull(grant.revokedAt());
        assertThrows(OAuthAuthorizationService.OAuthException.class,
                () -> service.token(Map.of("grant_type", "refresh_token",
                        "refresh_token", tokens.refreshToken())));

        OAuthModels.AuthorizeDecisionResponse decision2 = approve(Map.of("region", List.of("r1")));
        OAuthAuthorizationService.TokenResponse tokens2 = service.token(codeParams(decision2.code(), VERIFIER));
        service.revoke(tokens2.accessToken());
        OAuthGrant second = grantStore.findById("t1", codec.parseAndVerify(tokens2.accessToken()).grantId())
                .orElseThrow();
        assertEquals("REVOKED", second.status());
        service.revoke("not-a-real-token");
        service.revoke("");
        service.revoke(null);
        assertEquals("REVOKED", grantStore.findById("t1", second.id()).orElseThrow().status());
    }

    @Test
    void deniedDecisionReturnsAccessDeniedRedirectWithoutCreatingCode() {
        OAuthModels.AuthorizeDecisionResponse response = service.decide(principal,
                new OAuthModels.AuthorizeDecisionRequest(CLIENT_ID, REDIRECT_URI, "agent:read", "state-9",
                        CHALLENGE, "S256", false, Map.of()));
        assertFalse(response.approved());
        assertEquals("access_denied", response.error());
        assertTrue(response.redirectUrl().contains("error=access_denied"));
        assertTrue(response.redirectUrl().contains("state=state-9"));
    }

    @Test
    void approvalRejectsEmptyOrUnauthorizedResourceScopesAndInvalidPkce() {
        assertThrows(AiException.class, () -> service.decide(principal,
                new OAuthModels.AuthorizeDecisionRequest(CLIENT_ID, REDIRECT_URI, "agent:read", "state-1",
                        CHALLENGE, "S256", true, Map.of())));
        AiException forbidden = assertThrows(AiException.class, () -> service.decide(principal,
                new OAuthModels.AuthorizeDecisionRequest(CLIENT_ID, REDIRECT_URI, "agent:read", "state-1",
                        CHALLENGE, "S256", true, Map.of("region", List.of("unknown")))));
        assertEquals(403, forbidden.getCode());
        assertThrows(AiException.class, () -> service.decide(principal,
                new OAuthModels.AuthorizeDecisionRequest(CLIENT_ID, REDIRECT_URI, "agent:read", "state-1",
                        CHALLENGE, "plain", true, Map.of("region", List.of("r1")))));
    }

    @Test
    void authorizeRejectsUnknownClientBadRedirectAndUnsupportedScope() {
        assertThrows(AiException.class, () -> service.authorizeRedirectUrl(new OAuthModels.AuthorizeRequest(
                "code", "missing-client", REDIRECT_URI, "agent:read", "s", CHALLENGE, "S256")));
        assertThrows(AiException.class, () -> service.authorizeRedirectUrl(new OAuthModels.AuthorizeRequest(
                "code", CLIENT_ID, "https://evil.example.com/callback", "agent:read", "s", CHALLENGE, "S256")));
        assertThrows(AiException.class, () -> service.authorizeRedirectUrl(new OAuthModels.AuthorizeRequest(
                "code", CLIENT_ID, REDIRECT_URI, "agent:read other:write", "s", CHALLENGE, "S256")));
        OAuthAuthorizationService.OAuthException malformed = assertThrows(
                OAuthAuthorizationService.OAuthException.class,
                () -> service.token(Map.of("grant_type", "password")));
        assertEquals("unsupported_grant_type", malformed.error());
    }

    @Test
    void wildcardRedirectMatchesSubdomainAndRejectsEvilHostAndBareStar() {
        LocalDateTime now = LocalDateTime.now();
        clientStore.save(new OAuthClient(2L, null, "wildcard-client", "Wildcard Client",
                List.of("https://*.example.com/callback"), List.of("agent:read"), false, "ACTIVE",
                null, now, now));
        String redirect = service.authorizeRedirectUrl(new OAuthModels.AuthorizeRequest(
                "code", "wildcard-client", "https://app.example.com/callback", "agent:read", "s",
                CHALLENGE, "S256"));
        assertTrue(redirect.startsWith("/oauth/consent?"));
        assertThrows(AiException.class, () -> service.authorizeRedirectUrl(new OAuthModels.AuthorizeRequest(
                "code", "wildcard-client", "https://evil.example.com.evil.com/callback", "agent:read", "s",
                CHALLENGE, "S256")));
        assertThrows(AiException.class, () -> service.authorizeRedirectUrl(new OAuthModels.AuthorizeRequest(
                "code", "wildcard-client", "https://example.com/callback", "agent:read", "s",
                CHALLENGE, "S256")));

        clientStore.save(new OAuthClient(3L, null, "star-client", "Star Client",
                List.of("*"), List.of("agent:read"), false, "ACTIVE", null, now, now));
        assertThrows(AiException.class, () -> service.authorizeRedirectUrl(new OAuthModels.AuthorizeRequest(
                "code", "star-client", "https://evil.example.com/callback", "agent:read", "s",
                CHALLENGE, "S256")));
    }

    @Test
    void grantListingAndRevocationRespectOwnershipAndTenant() {
        OAuthModels.AuthorizeDecisionResponse decision = approve(Map.of("region", List.of("r1")));
        OAuthAuthorizationService.TokenResponse tokens = service.token(codeParams(decision.code(), VERIFIER));
        long grantId = codec.parseAndVerify(tokens.accessToken()).grantId();

        List<OAuthModels.GrantView> views = service.listGrants(principal);
        assertEquals(1, views.size());
        assertEquals("Demo MCP Client", views.get(0).clientName());
        assertEquals(List.of("r1"), views.get(0).resourceScopes().get("region"));

        PrincipalContext other = new PrincipalContext("t1", "u2", "TENANT", Set.of(), Map.of(),
                false, PrincipalContext.ActorType.HUMAN);
        AiException forbidden = assertThrows(AiException.class, () -> service.revokeGrant(other, grantId));
        assertEquals(403, forbidden.getCode());

        PrincipalContext foreignTenant = new PrincipalContext("t2", "u1", "TENANT", Set.of("ADMIN"),
                Map.of(), false, PrincipalContext.ActorType.HUMAN);
        AiException notFound = assertThrows(AiException.class,
                () -> service.revokeGrant(foreignTenant, grantId));
        assertEquals(404, notFound.getCode());

        OAuthModels.GrantView revoked = service.revokeGrant(principal, grantId);
        assertEquals("REVOKED", revoked.status());
        assertNotNull(revoked.revokedAt());
    }

    private OAuthModels.AuthorizeDecisionResponse approve(Map<String, List<String>> resourceScopes) {
        return service.decide(principal, new OAuthModels.AuthorizeDecisionRequest(
                CLIENT_ID, REDIRECT_URI, "agent:read", "state-1", CHALLENGE, "S256", true, resourceScopes));
    }

    private Map<String, String> codeParams(String code, String verifier) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("grant_type", "authorization_code");
        params.put("code", code);
        params.put("client_id", CLIENT_ID);
        params.put("redirect_uri", REDIRECT_URI);
        params.put("code_verifier", verifier);
        return params;
    }

    private static String s256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
