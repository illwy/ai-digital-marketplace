package com.aidigital.marketplace.shared.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Writes bytes into the public upload directory and returns an unguessable
 * /api/v1/uploads/... URL. Callers must not persist the original bytes.
 */
@Component
public class PublicUploadStorage {

    public static final String PUBLIC_PREFIX = "/api/v1/uploads/";
    public static final long ADMIN_MAX_BYTES = 5L * 1024 * 1024;
    public static final long GENERATED_MAX_BYTES = 20L * 1024 * 1024;
    public static final long GENERATED_VIDEO_MAX_BYTES = 32L * 1024 * 1024;
    private static final Pattern PUBLIC_URL = Pattern.compile(
            "^/api/v1/uploads/[0-9a-f]{32}\\.(png|jpg|jpeg|webp|gif|mp4)$");
    private static final Set<String> EXTENSIONS = Set.of("png", "jpg", "jpeg", "webp", "gif");

    private final Path uploadDir;
    private final long generatedMaxBytes;
    private final long generatedVideoMaxBytes;

    @Autowired
    public PublicUploadStorage(@Value("${app.upload.dir}") String uploadDir) {
        this(uploadDir, GENERATED_MAX_BYTES, GENERATED_VIDEO_MAX_BYTES);
    }

    PublicUploadStorage(String uploadDir, long generatedMaxBytes) {
        this(uploadDir, generatedMaxBytes, GENERATED_VIDEO_MAX_BYTES);
    }

    PublicUploadStorage(String uploadDir, long generatedMaxBytes, long generatedVideoMaxBytes) {
        this.uploadDir = Path.of(uploadDir);
        this.generatedMaxBytes = generatedMaxBytes;
        this.generatedVideoMaxBytes = generatedVideoMaxBytes;
    }

    public static boolean isPublicUploadUrl(String raw) {
        return raw != null && PUBLIC_URL.matcher(raw).matches();
    }

    public static String sniffImageExtension(byte[] content) {
        return content == null ? null : sniff(content);
    }

    public static String mimeForExtension(String extension) {
        return mimeOf(normalizeExtension(extension));
    }

    public String storeAdminImage(byte[] content, String extension) {
        String normalized = normalizeExtension(extension);
        return write(content, normalized, mimeOf(normalized), ADMIN_MAX_BYTES).publicUrl();
    }

    public StoredPublicUpload storeReferenceImage(byte[] content) {
        if (content == null || content.length == 0) {
            throw new PublicUploadException("PUBLIC_UPLOAD_EMPTY", "图像内容为空");
        }
        if (content.length > ADMIN_MAX_BYTES) {
            throw new PublicUploadException("PUBLIC_UPLOAD_TOO_LARGE", "参考图不能超过 5MB");
        }
        String extension = sniff(content);
        if (extension == null) {
            throw new PublicUploadException("PUBLIC_UPLOAD_TYPE_UNSUPPORTED", "仅支持 png/jpg/webp/gif 图片");
        }
        return write(content, extension, mimeOf(extension), ADMIN_MAX_BYTES);
    }

    public StoredUploadBytes readPublicUploadImage(String publicUrl) {
        if (!isPublicUploadUrl(publicUrl)) {
            throw new PublicUploadException("PUBLIC_UPLOAD_NOT_FOUND", "无效的站内图片地址");
        }
        String filename = publicUrl.substring(PUBLIC_PREFIX.length());
        Path dir = uploadDir.toAbsolutePath().normalize();
        Path target = dir.resolve(filename).normalize();
        if (!target.startsWith(dir) || !Files.isRegularFile(target) || Files.isSymbolicLink(target)) {
            throw new PublicUploadException("PUBLIC_UPLOAD_NOT_FOUND", "参考图不存在");
        }
        try {
            long size = Files.size(target);
            if (size <= 0 || size > generatedMaxBytes) {
                throw new PublicUploadException("PUBLIC_UPLOAD_TOO_LARGE", "参考图超过可读取大小");
            }
            byte[] bytes = Files.readAllBytes(target);
            String extension = sniff(bytes);
            if (extension == null) {
                throw new PublicUploadException("PUBLIC_UPLOAD_TYPE_UNSUPPORTED", "仅支持 png/jpg/webp/gif 图片");
            }
            return new StoredUploadBytes(bytes, filename, extension, mimeOf(extension));
        } catch (PublicUploadException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new PublicUploadException("PUBLIC_UPLOAD_NOT_FOUND", "无法读取参考图");
        }
    }

    public record StoredUploadBytes(byte[] bytes, String filename, String extension, String mimeType) {}

    public StoredPublicUpload storeGeneratedImage(byte[] content) {
        if (content == null || content.length == 0) {
            throw new PublicUploadException("PUBLIC_UPLOAD_EMPTY", "图像内容为空");
        }
        if (content.length > generatedMaxBytes) {
            throw new PublicUploadException("PUBLIC_UPLOAD_TOO_LARGE", "图像超过可保存的大小");
        }
        String extension = sniff(content);
        if (extension == null) {
            throw new PublicUploadException("PUBLIC_UPLOAD_TYPE_UNSUPPORTED", "只保存 png、jpeg、webp 或 gif 图像");
        }
        return write(content, extension, mimeOf(extension), generatedMaxBytes);
    }

    public StoredPublicUpload storeGeneratedVideo(byte[] content) {
        if (content == null || content.length == 0) {
            throw new PublicUploadException("PUBLIC_UPLOAD_EMPTY", "视频内容为空");
        }
        if (content.length > generatedVideoMaxBytes) {
            throw new PublicUploadException("PUBLIC_UPLOAD_TOO_LARGE", "视频超过可保存的大小");
        }
        if (!isMp4(content)) {
            throw new PublicUploadException("PUBLIC_UPLOAD_TYPE_UNSUPPORTED", "只保存 mp4 视频");
        }
        return write(content, "mp4", "video/mp4", generatedVideoMaxBytes);
    }

    public void deleteQuietly(Path file) {
        if (file == null) {
            return;
        }
        try {
            Path dir = uploadDir.toAbsolutePath().normalize();
            Path target = file.toAbsolutePath().normalize();
            if (target.startsWith(dir)) {
                Files.deleteIfExists(target);
            }
        } catch (IOException ignored) {
            // Best-effort cleanup. The caller already failed the task.
        }
    }

    private StoredPublicUpload write(byte[] content, String extension, String mime, long maxBytes) {
        if (content == null || content.length == 0) {
            throw new PublicUploadException("PUBLIC_UPLOAD_EMPTY", "图像内容为空");
        }
        if (content.length > maxBytes) {
            throw new PublicUploadException("PUBLIC_UPLOAD_TOO_LARGE", "图像超过可保存的大小");
        }
        String stored = UUID.randomUUID().toString().replace("-", "") + "." + extension;
        Path dir = uploadDir.toAbsolutePath().normalize();
        Path target = dir.resolve(stored).normalize();
        if (!target.startsWith(dir)) {
            throw new PublicUploadException("PUBLIC_UPLOAD_FAILED", "无法保存上传文件");
        }
        try {
            Files.createDirectories(dir);
            Files.write(target, content, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException ex) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException ignored) {
                // The original IO failure is reported without the file contents.
            }
            throw new PublicUploadException("PUBLIC_UPLOAD_FAILED", "无法保存上传文件");
        }
        return new StoredPublicUpload(PUBLIC_PREFIX + stored, target, mime);
    }

    private static String normalizeExtension(String extension) {
        if (extension == null) {
            throw new PublicUploadException("PUBLIC_UPLOAD_TYPE_UNSUPPORTED", "只保存 png、jpeg、webp 或 gif 图像");
        }
        String value = extension.toLowerCase(Locale.ROOT);
        if (!EXTENSIONS.contains(value)) {
            throw new PublicUploadException("PUBLIC_UPLOAD_TYPE_UNSUPPORTED", "只保存 png、jpeg、webp 或 gif 图像");
        }
        return value;
    }

    private static String mimeOf(String extension) {
        return switch (extension) {
            case "png" -> "image/png";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            default -> "image/jpeg";
        };
    }

    private static String sniff(byte[] content) {
        if (content.length >= 8
                && (content[0] & 0xff) == 0x89
                && content[1] == 0x50
                && content[2] == 0x4e
                && content[3] == 0x47
                && content[4] == 0x0d
                && content[5] == 0x0a
                && content[6] == 0x1a
                && content[7] == 0x0a) {
            return "png";
        }
        if (content.length >= 3
                && (content[0] & 0xff) == 0xff
                && (content[1] & 0xff) == 0xd8
                && (content[2] & 0xff) == 0xff) {
            return "jpg";
        }
        if (content.length >= 6
                && content[0] == 'G'
                && content[1] == 'I'
                && content[2] == 'F'
                && content[3] == '8'
                && (content[4] == '7' || content[4] == '9')
                && content[5] == 'a') {
            return "gif";
        }
        if (content.length >= 12
                && content[0] == 'R'
                && content[1] == 'I'
                && content[2] == 'F'
                && content[3] == 'F'
                && content[8] == 'W'
                && content[9] == 'E'
                && content[10] == 'B'
                && content[11] == 'P') {
            return "webp";
        }
        return null;
    }

    private static boolean isMp4(byte[] content) {
        return content.length >= 12
                && content[4] == 'f'
                && content[5] == 't'
                && content[6] == 'y'
                && content[7] == 'p';
    }
}
