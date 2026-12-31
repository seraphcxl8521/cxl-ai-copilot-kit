package com.cxl.ai.copilot.oauth.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "cxl.ai.oauth")
public class AgentOAuthProperties {
    private boolean enabled = true;
    private String issuer = "http://localhost:8080";
    private boolean dcrEnabled = true;
    private List<String> allowedRedirectHosts = new ArrayList<>();
    private long accessTokenTtlSeconds = 3600;
    private long refreshTokenTtlSeconds = 2592000;
    private int dcrRateLimitPerMinute = 30;
    private long dcrRateLimitWindowSeconds = 60;
    private List<String> allowedScopes = new ArrayList<>(List.of("agent:read"));
    private String requiredScope = "";
    private String jwtSecret = "";
    private String adminAuthority = "ADMIN";
    private String consentPath = "/oauth/consent";
    private String mcpPath = "/mcp";
    private boolean trustForwardedHeaders = false;
    private boolean consentOriginCheckEnabled = true;
    private long jwtClockSkewSeconds = 30;
    private String jwtExpectedAudience = "";

    public String effectiveRequiredScope() {
        if (requiredScope != null && !requiredScope.isBlank()) {
            return requiredScope.trim();
        }
        if (allowedScopes != null && !allowedScopes.isEmpty()) {
            return allowedScopes.get(0);
        }
        return "agent:read";
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getIssuer() { return issuer; }
    public void setIssuer(String issuer) { this.issuer = issuer; }
    public boolean isDcrEnabled() { return dcrEnabled; }
    public void setDcrEnabled(boolean dcrEnabled) { this.dcrEnabled = dcrEnabled; }
    public List<String> getAllowedRedirectHosts() { return allowedRedirectHosts; }
    public void setAllowedRedirectHosts(List<String> allowedRedirectHosts) {
        this.allowedRedirectHosts = allowedRedirectHosts == null ? new ArrayList<>() : new ArrayList<>(allowedRedirectHosts);
    }
    public long getAccessTokenTtlSeconds() { return accessTokenTtlSeconds; }
    public void setAccessTokenTtlSeconds(long accessTokenTtlSeconds) { this.accessTokenTtlSeconds = accessTokenTtlSeconds; }
    public long getRefreshTokenTtlSeconds() { return refreshTokenTtlSeconds; }
    public void setRefreshTokenTtlSeconds(long refreshTokenTtlSeconds) { this.refreshTokenTtlSeconds = refreshTokenTtlSeconds; }
    public int getDcrRateLimitPerMinute() { return dcrRateLimitPerMinute; }
    public void setDcrRateLimitPerMinute(int dcrRateLimitPerMinute) { this.dcrRateLimitPerMinute = dcrRateLimitPerMinute; }
    public long getDcrRateLimitWindowSeconds() { return dcrRateLimitWindowSeconds; }
    public void setDcrRateLimitWindowSeconds(long dcrRateLimitWindowSeconds) { this.dcrRateLimitWindowSeconds = dcrRateLimitWindowSeconds; }
    public List<String> getAllowedScopes() { return allowedScopes; }
    public void setAllowedScopes(List<String> allowedScopes) {
        this.allowedScopes = allowedScopes == null || allowedScopes.isEmpty()
                ? new ArrayList<>(List.of("agent:read")) : new ArrayList<>(allowedScopes);
    }
    public String getRequiredScope() { return requiredScope; }
    public void setRequiredScope(String requiredScope) { this.requiredScope = requiredScope; }
    public String getJwtSecret() { return jwtSecret; }
    public void setJwtSecret(String jwtSecret) { this.jwtSecret = jwtSecret; }
    public String getAdminAuthority() { return adminAuthority; }
    public void setAdminAuthority(String adminAuthority) { this.adminAuthority = adminAuthority; }
    public String getConsentPath() { return consentPath; }
    public void setConsentPath(String consentPath) { this.consentPath = consentPath; }
    public String getMcpPath() { return mcpPath; }
    public void setMcpPath(String mcpPath) { this.mcpPath = mcpPath; }
    public boolean isTrustForwardedHeaders() { return trustForwardedHeaders; }
    public void setTrustForwardedHeaders(boolean trustForwardedHeaders) { this.trustForwardedHeaders = trustForwardedHeaders; }
    public boolean isConsentOriginCheckEnabled() { return consentOriginCheckEnabled; }
    public void setConsentOriginCheckEnabled(boolean consentOriginCheckEnabled) { this.consentOriginCheckEnabled = consentOriginCheckEnabled; }
    public long getJwtClockSkewSeconds() { return jwtClockSkewSeconds; }
    public void setJwtClockSkewSeconds(long jwtClockSkewSeconds) { this.jwtClockSkewSeconds = jwtClockSkewSeconds; }
    public String getJwtExpectedAudience() { return jwtExpectedAudience; }
    public void setJwtExpectedAudience(String jwtExpectedAudience) {
        this.jwtExpectedAudience = jwtExpectedAudience == null ? "" : jwtExpectedAudience.trim();
    }
}
