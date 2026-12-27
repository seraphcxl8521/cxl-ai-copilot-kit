package com.cxl.ai.copilot.mcp.gateway;

public record ToolExecutionResult(boolean success, String message, Object data) {
    public static ToolExecutionResult ok(Object data) {
        return new ToolExecutionResult(true, null, data);
    }

    public static ToolExecutionResult failure(String message) {
        return new ToolExecutionResult(false, message, null);
    }
}
