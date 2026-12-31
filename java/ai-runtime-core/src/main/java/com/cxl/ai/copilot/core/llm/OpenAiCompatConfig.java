package com.cxl.ai.copilot.core.llm;

public class OpenAiCompatConfig {
    private String baseUrl = "";
    private String apiKey = "";
    private String model = "gpt-4o-mini";
    private int maxTokens = 1500;
    private int timeoutSeconds = 60;
    private int firstTokenTimeoutSeconds = 15;
    private double temperature = 0.2;
    private String chatCompletionsPath = "";

    public OpenAiCompatConfig() {
    }

    public OpenAiCompatConfig(String baseUrl, String apiKey, String model,
                               int maxTokens, int timeoutSeconds, int firstTokenTimeoutSeconds) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.maxTokens = maxTokens;
        this.timeoutSeconds = timeoutSeconds;
        this.firstTokenTimeoutSeconds = firstTokenTimeoutSeconds;
    }

    public boolean isOnline() {
        return hasText(apiKey) && hasText(baseUrl);
    }

    public String effectiveModel() {
        return hasText(model) ? model.trim() : "gpt-4o-mini";
    }

    public String effectiveBaseUrl() {
        return baseUrl == null ? "" : baseUrl.trim();
    }

    public String effectiveApiKey() {
        return apiKey == null ? "" : apiKey.trim();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public int getMaxTokens() {
        return maxTokens;
    }

    public void setMaxTokens(int maxTokens) {
        this.maxTokens = maxTokens;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public int getFirstTokenTimeoutSeconds() {
        return firstTokenTimeoutSeconds;
    }

    public void setFirstTokenTimeoutSeconds(int firstTokenTimeoutSeconds) {
        this.firstTokenTimeoutSeconds = firstTokenTimeoutSeconds;
    }

    public double getTemperature() {
        return temperature;
    }

    public void setTemperature(double temperature) {
        this.temperature = temperature;
    }

    public String getChatCompletionsPath() {
        return chatCompletionsPath;
    }

    public void setChatCompletionsPath(String chatCompletionsPath) {
        this.chatCompletionsPath = chatCompletionsPath;
    }
}
