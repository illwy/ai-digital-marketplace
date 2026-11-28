package com.aidigital.marketplace.generation.infrastructure.adapter;

public class MediaProviderException extends RuntimeException {

    private final String code;

    public MediaProviderException(String code, String message) {
        super(message);
        this.code = code;
    }

    public MediaProviderException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}

