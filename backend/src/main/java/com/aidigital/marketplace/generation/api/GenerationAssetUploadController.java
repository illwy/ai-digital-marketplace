package com.aidigital.marketplace.generation.api;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.aidigital.marketplace.shared.storage.PublicUploadException;
import com.aidigital.marketplace.shared.storage.PublicUploadStorage;
import com.aidigital.marketplace.shared.storage.StoredPublicUpload;
import com.aidigital.marketplace.shared.web.ApiException;
import com.aidigital.marketplace.shared.web.DataResponse;

/**
 * 用户侧生成参考图上传。通过魔数嗅探校验真实图片格式后写入公共上传目录，
 * 返回站内路径 /api/v1/uploads/... 供生图编辑与图生视频任务引用。
 */
@RestController
@RequestMapping("/api/v1/generation-assets")
public class GenerationAssetUploadController {

    private final PublicUploadStorage storage;

    public GenerationAssetUploadController(PublicUploadStorage storage) {
        this.storage = storage;
    }

    @PostMapping(value = "/reference-images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public DataResponse<Map<String, String>> uploadReferenceImage(@RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UPLOAD_EMPTY", "请选择要上传的参考图");
        }
        if (file.getSize() > PublicUploadStorage.ADMIN_MAX_BYTES) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UPLOAD_TOO_LARGE", "参考图不能超过 5MB");
        }
        String contentType = file.getContentType();
        if (contentType != null && !contentType.isBlank()
                && !contentType.toLowerCase(Locale.ROOT).startsWith("image/")) {
            throw new ApiException(
                    HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UPLOAD_TYPE_UNSUPPORTED", "仅支持上传图片文件");
        }
        try {
            StoredPublicUpload stored = storage.storeReferenceImage(file.getBytes());
            return new DataResponse<>(Map.of(
                    "url", stored.publicUrl(),
                    "mimeType", stored.mimeType()));
        } catch (PublicUploadException ex) {
            HttpStatus status = switch (ex.getCode()) {
                case "PUBLIC_UPLOAD_TYPE_UNSUPPORTED" -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
                case "PUBLIC_UPLOAD_FAILED" -> HttpStatus.INTERNAL_SERVER_ERROR;
                default -> HttpStatus.BAD_REQUEST;
            };
            throw new ApiException(status, ex.getCode(), ex.getMessage());
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "PUBLIC_UPLOAD_FAILED", "无法保存参考图");
        }
    }
}
