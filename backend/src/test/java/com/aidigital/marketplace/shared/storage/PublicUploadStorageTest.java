package com.aidigital.marketplace.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PublicUploadStorageTest {

    private static final byte[] PNG = new byte[] {
            (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00
    };

    @TempDir
    Path directory;

    @Test
    void storesSniffedPngAsPublicUploadUrl() throws Exception {
        PublicUploadStorage storage = new PublicUploadStorage(directory.toString(), 1024);
        StoredPublicUpload stored = storage.storeGeneratedImage(PNG);

        assertThat(stored.publicUrl()).matches("/api/v1/uploads/[0-9a-f]{32}\\.png");
        assertThat(stored.mimeType()).isEqualTo("image/png");
        assertThat(Files.readAllBytes(stored.file())).isEqualTo(PNG);
        assertThat(PublicUploadStorage.isPublicUploadUrl(stored.publicUrl())).isTrue();
    }

    @Test
    void rejectsNonImageBytesAndOversizedPayloadsWithoutWriting() throws Exception {
        PublicUploadStorage storage = new PublicUploadStorage(directory.toString(), PNG.length - 1);

        assertThatThrownBy(() -> storage.storeGeneratedImage(new byte[] {'n', 'o', 't', '-'}))
                .isInstanceOf(PublicUploadException.class)
                .extracting(ex -> ((PublicUploadException) ex).getCode())
                .isEqualTo("PUBLIC_UPLOAD_TYPE_UNSUPPORTED");
        assertThatThrownBy(() -> storage.storeGeneratedImage(PNG))
                .isInstanceOf(PublicUploadException.class)
                .extracting(ex -> ((PublicUploadException) ex).getCode())
                .isEqualTo("PUBLIC_UPLOAD_TOO_LARGE");
        try (var listed = Files.list(directory)) {
            assertThat(listed.toList()).isEmpty();
        }
    }

    @Test
    void storesSniffedMp4AndRejectsOtherVideoBytes() throws Exception {
        byte[] mp4 = new byte[] {0x00, 0x00, 0x00, 0x18, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};
        PublicUploadStorage storage = new PublicUploadStorage(directory.toString(), 1024, 1024);

        StoredPublicUpload stored = storage.storeGeneratedVideo(mp4);

        assertThat(stored.publicUrl()).matches("/api/v1/uploads/[0-9a-f]{32}\\.mp4");
        assertThat(stored.mimeType()).isEqualTo("video/mp4");
        assertThat(Files.readAllBytes(stored.file())).isEqualTo(mp4);
        assertThat(PublicUploadStorage.isPublicUploadUrl(stored.publicUrl())).isTrue();
        assertThatThrownBy(() -> storage.storeGeneratedVideo(new byte[] {'n', 'o', 't', '-'}))
                .isInstanceOf(PublicUploadException.class)
                .extracting(ex -> ((PublicUploadException) ex).getCode())
                .isEqualTo("PUBLIC_UPLOAD_TYPE_UNSUPPORTED");
    }

    @Test
    void storesAndReadsReferenceImageAndRejectsPathTraversalOrNonImage() throws Exception {
        PublicUploadStorage storage = new PublicUploadStorage(directory.toString(), 1024, 1024);
        StoredPublicUpload stored = storage.storeReferenceImage(PNG);

        assertThat(stored.publicUrl()).matches("/api/v1/uploads/[0-9a-f]{32}\\.png");
        PublicUploadStorage.StoredUploadBytes loaded = storage.readPublicUploadImage(stored.publicUrl());
        assertThat(loaded.bytes()).isEqualTo(PNG);
        assertThat(loaded.mimeType()).isEqualTo("image/png");
        assertThat(loaded.extension()).isEqualTo("png");

        byte[] mp4 = new byte[] {0x00, 0x00, 0x00, 0x18, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};
        StoredPublicUpload video = storage.storeGeneratedVideo(mp4);
        assertThatThrownBy(() -> storage.readPublicUploadImage(video.publicUrl()))
                .isInstanceOf(PublicUploadException.class)
                .extracting(ex -> ((PublicUploadException) ex).getCode())
                .isEqualTo("PUBLIC_UPLOAD_TYPE_UNSUPPORTED");

        assertThatThrownBy(() -> storage.readPublicUploadImage("/api/v1/uploads/../etc/passwd"))
                .isInstanceOf(PublicUploadException.class)
                .extracting(ex -> ((PublicUploadException) ex).getCode())
                .isEqualTo("PUBLIC_UPLOAD_NOT_FOUND");
    }
}
