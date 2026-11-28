package com.aidigital.marketplace.shared.storage;

public class PublicUploadException extends RuntimeException {

    private final String code;

    public PublicUploadException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
