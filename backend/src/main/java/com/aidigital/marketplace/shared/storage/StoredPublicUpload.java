package com.aidigital.marketplace.shared.storage;

import java.nio.file.Path;

public record StoredPublicUpload(String publicUrl, Path file, String mimeType) {
}
