package com.cxl.ai.assistant.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "cxl.ai.assistant")
public class AiAssistantProperties {
    private boolean enabled = true;
    private String basePath = "/api/assistant";
    private String knowledgeDir = "";
    private String appName = "业务系统";
    private int retentionDays = 90;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getBasePath() { return basePath; }
    public void setBasePath(String basePath) { this.basePath = basePath; }
    public String getKnowledgeDir() { return knowledgeDir; }
    public void setKnowledgeDir(String knowledgeDir) { this.knowledgeDir = knowledgeDir; }
    public String getAppName() { return appName; }
    public void setAppName(String appName) { this.appName = appName; }
    public int getRetentionDays() { return retentionDays; }
    public void setRetentionDays(int retentionDays) { this.retentionDays = retentionDays; }
}
