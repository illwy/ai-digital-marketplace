package com.aidigital.marketplace.generation.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.aidigital.marketplace.shared.storage.PublicUploadStorage;
import com.aidigital.marketplace.shared.web.GlobalExceptionHandler;

class GenerationAssetUploadControllerTest {

    private static final byte[] PNG = new byte[] {
            (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00
    };

    @TempDir
    Path uploadDir;

    @Test
    void uploadsValidReferenceImageAndRejectsEmptyOversizedOrFakeBytes() throws Exception {
        PublicUploadStorage storage = new PublicUploadStorage(uploadDir.toString());
        GenerationAssetUploadController controller = new GenerationAssetUploadController(storage);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        MockMultipartFile validPng = new MockMultipartFile("file", "ref.png", MediaType.IMAGE_PNG_VALUE, PNG);
        mvc.perform(multipart("/api/v1/generation-assets/reference-images").file(validPng))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.url", Matchers.matchesPattern("/api/v1/uploads/[0-9a-f]{32}\\.png")))
                .andExpect(jsonPath("$.data.mimeType").value("image/png"));

        MockMultipartFile empty = new MockMultipartFile("file", "empty.png", MediaType.IMAGE_PNG_VALUE, new byte[0]);
        mvc.perform(multipart("/api/v1/generation-assets/reference-images").file(empty))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("UPLOAD_EMPTY"));

        MockMultipartFile oversized = new MockMultipartFile(
                "file", "big.png", MediaType.IMAGE_PNG_VALUE, new byte[(int) PublicUploadStorage.ADMIN_MAX_BYTES + 1]);
        mvc.perform(multipart("/api/v1/generation-assets/reference-images").file(oversized))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("UPLOAD_TOO_LARGE"));

        MockMultipartFile fakePng = new MockMultipartFile(
                "file", "fake.png", MediaType.IMAGE_PNG_VALUE, "not-an-image".getBytes());
        mvc.perform(multipart("/api/v1/generation-assets/reference-images").file(fakePng))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error.code").value("PUBLIC_UPLOAD_TYPE_UNSUPPORTED"));
    }
}
