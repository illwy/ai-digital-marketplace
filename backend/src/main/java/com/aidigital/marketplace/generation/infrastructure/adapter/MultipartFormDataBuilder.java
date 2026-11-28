package com.aidigital.marketplace.generation.infrastructure.adapter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Minimal RFC 7578 multipart/form-data encoder for upstream image edit requests.
 */
final class MultipartFormDataBuilder {

    private final String boundary;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    MultipartFormDataBuilder() {
        this("----Sub2ApiBoundary" + UUID.randomUUID().toString().replace("-", ""));
    }

    MultipartFormDataBuilder(String boundary) {
        this.boundary = boundary;
    }

    String contentTypeHeader() {
        return "multipart/form-data; boundary=" + boundary;
    }

    void addText(String name, String value) {
        if (name == null || value == null) {
            return;
        }
        try {
            out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
            out.write(("Content-Disposition: form-data; name=\"" + sanitizeToken(name) + "\"\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write(value.getBytes(StandardCharsets.UTF_8));
            out.write("\r\n".getBytes(StandardCharsets.ISO_8859_1));
        } catch (IOException ex) {
            throw new IllegalStateException("multipart text write failed", ex);
        }
    }

    void addFile(String fieldName, String filename, String contentType, byte[] content) {
        if (fieldName == null || content == null || content.length == 0) {
            return;
        }
        String safeName = sanitizeToken(fieldName);
        String safeFile = sanitizeToken(filename == null || filename.isBlank() ? "image.png" : filename);
        String safeType = contentType == null || contentType.isBlank()
                ? "application/octet-stream"
                : contentType.replace("\r", "").replace("\n", "");
        try {
            out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
            out.write(("Content-Disposition: form-data; name=\"" + safeName + "\"; filename=\"" + safeFile + "\"\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write(("Content-Type: " + safeType + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            out.write(content);
            out.write("\r\n".getBytes(StandardCharsets.ISO_8859_1));
        } catch (IOException ex) {
            throw new IllegalStateException("multipart file write failed", ex);
        }
    }

    byte[] build() {
        try {
            out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.ISO_8859_1));
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("multipart close failed", ex);
        }
    }

    private static String sanitizeToken(String raw) {
        return raw.replace("\r", "").replace("\n", "").replace("\"", "").replace("\\", "");
    }
}
