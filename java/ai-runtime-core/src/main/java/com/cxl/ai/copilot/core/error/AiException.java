package com.cxl.ai.copilot.core.error;

public class AiException extends RuntimeException {
    private final int code;

    public AiException(int code, String message) {
        super(message);
        this.code = code;
    }

    public AiException(int code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public int getCode() {
        return code;
    }

    public static AiException badRequest(String message) {
        return new AiException(400, message);
    }

    public static AiException unauthorized(String message) {
        return new AiException(401, message);
    }

    public static AiException forbidden(String message) {
        return new AiException(403, message);
    }

    public static AiException notFound(String message) {
        return new AiException(404, message);
    }

    public static AiException conflict(String message) {
        return new AiException(409, message);
    }

    public static AiException tooManyRequests(String message) {
        return new AiException(429, message);
    }
}
