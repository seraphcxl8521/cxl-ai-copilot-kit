package com.cxl.ai.copilot.mcp.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "cxl.ai.mcp")
public class AgentMcpProperties {
    private boolean enabled = true;
    private String path = "/mcp";
    private String serverName = "cxl-ai-copilot-mcp";
    private String serverVersion = "1.0.0";
    private String resourceMetadataUrl = "/.well-known/oauth-protected-resource";
    private RateLimit rateLimit = new RateLimit();

    public static class RateLimit {
        private int perMinute = 30;
        private int perDay = 1000;

        public int getPerMinute() {
            return perMinute;
        }

        public void setPerMinute(int perMinute) {
            this.perMinute = perMinute;
        }

        public int getPerDay() {
            return perDay;
        }

        public void setPerDay(int perDay) {
            this.perDay = perDay;
        }
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getServerName() { return serverName; }
    public void setServerName(String serverName) { this.serverName = serverName; }
    public String getServerVersion() { return serverVersion; }
    public void setServerVersion(String serverVersion) { this.serverVersion = serverVersion; }
    public String getResourceMetadataUrl() { return resourceMetadataUrl; }
    public void setResourceMetadataUrl(String resourceMetadataUrl) { this.resourceMetadataUrl = resourceMetadataUrl; }
    public RateLimit getRateLimit() { return rateLimit; }
    public void setRateLimit(RateLimit rateLimit) { this.rateLimit = rateLimit; }
}
