package com.cxl.ai.copilot.assistant.autoconfigure;

import com.cxl.ai.copilot.core.llm.OpenAiCompatConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "cxl.ai.assistant")
public class AiAssistantProperties {
    private boolean enabled = true;
    private String basePath = "/api/assistant";
    private String knowledgeDir = "";
    private String appName = "业务系统";
    private int retentionDays = 90;
    private String cleanupCron = "0 30 3 * * *";
    private long knowledgeReloadIntervalMs = 30_000L;
    private boolean failFast = true;
    private boolean verifyChecksum = true;
    private boolean failOnChecksumMismatch = true;
    private String baseUrl = "";
    private String apiKey = "";
    private String model = "gpt-4o-mini";
    private int maxTokens = 1500;
    private int timeoutSeconds = 60;
    private int firstTokenTimeoutSeconds = 15;
    private double temperature = 0.2;
    private String chatCompletionsPath = "";
    private RateLimit rateLimit = new RateLimit();
    private Prompt prompt = new Prompt();
    private List<String> assistantTools = new ArrayList<>();

    public boolean isOnline() {
        return enabled
                && baseUrl != null && !baseUrl.isBlank()
                && apiKey != null && !apiKey.isBlank();
    }

    public OpenAiCompatConfig toOpenAiConfig() {
        OpenAiCompatConfig config = new OpenAiCompatConfig(
                baseUrl, apiKey, model, maxTokens, timeoutSeconds, firstTokenTimeoutSeconds);
        config.setTemperature(temperature);
        config.setChatCompletionsPath(chatCompletionsPath);
        return config;
    }

    public static class RateLimit {
        private int perMinute = 10;
        private int perDay = 200;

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

    public static class Prompt {
        private String systemPrompt = "";
        private String privacyHint = "请勿输入手机号、身份证号等敏感个人信息。";

        public String getSystemPrompt() {
            return systemPrompt;
        }

        public void setSystemPrompt(String systemPrompt) {
            this.systemPrompt = systemPrompt;
        }

        public String getPrivacyHint() {
            return privacyHint;
        }

        public void setPrivacyHint(String privacyHint) {
            this.privacyHint = privacyHint;
        }
    }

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
    public String getCleanupCron() { return cleanupCron; }
    public void setCleanupCron(String cleanupCron) { this.cleanupCron = cleanupCron; }
    public long getKnowledgeReloadIntervalMs() { return knowledgeReloadIntervalMs; }
    public void setKnowledgeReloadIntervalMs(long knowledgeReloadIntervalMs) {
        this.knowledgeReloadIntervalMs = knowledgeReloadIntervalMs;
    }
    public boolean isFailFast() { return failFast; }
    public void setFailFast(boolean failFast) { this.failFast = failFast; }
    public boolean isVerifyChecksum() { return verifyChecksum; }
    public void setVerifyChecksum(boolean verifyChecksum) { this.verifyChecksum = verifyChecksum; }
    public boolean isFailOnChecksumMismatch() { return failOnChecksumMismatch; }
    public void setFailOnChecksumMismatch(boolean failOnChecksumMismatch) { this.failOnChecksumMismatch = failOnChecksumMismatch; }
    public double getTemperature() { return temperature; }
    public void setTemperature(double temperature) { this.temperature = temperature; }
    public String getChatCompletionsPath() { return chatCompletionsPath; }
    public void setChatCompletionsPath(String chatCompletionsPath) { this.chatCompletionsPath = chatCompletionsPath; }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public int getMaxTokens() { return maxTokens; }
    public void setMaxTokens(int maxTokens) { this.maxTokens = maxTokens; }
    public int getTimeoutSeconds() { return timeoutSeconds; }
    public void setTimeoutSeconds(int timeoutSeconds) { this.timeoutSeconds = timeoutSeconds; }
    public int getFirstTokenTimeoutSeconds() { return firstTokenTimeoutSeconds; }
    public void setFirstTokenTimeoutSeconds(int firstTokenTimeoutSeconds) { this.firstTokenTimeoutSeconds = firstTokenTimeoutSeconds; }
    public RateLimit getRateLimit() { return rateLimit; }
    public void setRateLimit(RateLimit rateLimit) { this.rateLimit = rateLimit; }
    public Prompt getPrompt() { return prompt; }
    public void setPrompt(Prompt prompt) { this.prompt = prompt; }
    public List<String> getAssistantTools() { return assistantTools; }
    public void setAssistantTools(List<String> assistantTools) {
        this.assistantTools = assistantTools == null ? new ArrayList<>() : new ArrayList<>(assistantTools);
    }
}
