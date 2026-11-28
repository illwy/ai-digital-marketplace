package com.aidigital.marketplace.generation.infrastructure.adapter;

import java.net.URI;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.aidigital.marketplace.generation.config.GenerationProperties;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationModelEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;
import com.aidigital.marketplace.shared.storage.PublicUploadException;
import com.aidigital.marketplace.shared.storage.PublicUploadStorage;
import com.aidigital.marketplace.shared.storage.StoredPublicUpload;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sub2API media gateway. Base URL includes /v1.
 * OpenAI and Grok images use synchronous POST /images/generations.
 * Inline b64_json is decoded into the public upload directory and only the local URL is kept.
 * Grok video uses POST /videos/generations and GET /videos/{request_id}.
 * Authorization is always Bearer. Base64 and data URLs are never persisted.
 * Provider video content URLs are downloaded with that Bearer and stored as local uploads.
 */
@Component
public class Sub2ApiMediaProviderAdapter implements MediaProviderAdapter {

    public static final String ADAPTER_CODE = "SUB2API_MEDIA";
    static final int MAX_IMAGE_HTTP_BYTES = 32 * 1024 * 1024;

    private final ObjectMapper objectMapper;
    private final GenerationProperties properties;
    private final GenericHttpRequestFactory requestFactory;
    private final PinnedGenerationHttpClient httpClient;
    private final GenerationHttpUrlGuard urlGuard;
    private final PublicUploadStorage uploads;

    @Autowired
    public Sub2ApiMediaProviderAdapter(
            ObjectMapper objectMapper,
            GenerationProperties properties,
            GenerationHttpUrlGuard urlGuard,
            PublicUploadStorage uploads) {
        this(objectMapper, properties, new GenericHttpRequestFactory(objectMapper, urlGuard),
                new PinnedGenerationHttpClient(urlGuard), urlGuard, uploads);
    }

    Sub2ApiMediaProviderAdapter(
            ObjectMapper objectMapper,
            GenerationProperties properties,
            GenericHttpRequestFactory requestFactory,
            PinnedGenerationHttpClient httpClient,
            GenerationHttpUrlGuard urlGuard,
            PublicUploadStorage uploads) {
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.requestFactory = requestFactory;
        this.httpClient = httpClient;
        this.urlGuard = urlGuard;
        this.uploads = Objects.requireNonNull(uploads);
    }

    @Override
    public boolean supports(String adapterCode) {
        return ADAPTER_CODE.equals(adapterCode);
    }

    @Override
    public BuiltHttpRequest buildSubmitRequest(MediaSubmitCommand command) {
        return buildSubmitMetadata(command, null);
    }

    private BuiltHttpRequest buildSubmitMetadata(MediaSubmitCommand command, String multipartContentType) {
        String media = mediaOf(command.model(), command.task());
        Platform platform = requirePlatform(command.provider());
        requireCapability(platform, media, command.provider().getExecutionMode());
        requireV1Base(command.provider().getBaseUrl());
        requireCredential(command.credential());
        boolean video = "VIDEO".equals(media);
        JsonNode params = readParams(command.task().getParamsJson());
        List<String> imageRefs = video ? List.of() : extractImageRefs(params);
        if (!video && !imageRefs.isEmpty()) {
            BuiltHttpRequest built = requestFactory.build(
                    "POST",
                    command.provider().getBaseUrl(),
                    "/images/edits",
                    forceBearer(command.provider()),
                    command.task(),
                    command.credential(),
                    null);
            Map<String, String> headers = new LinkedHashMap<>(built.headers());
            headers.put("Content-Type", multipartContentType != null
                    ? multipartContentType
                    : new MultipartFormDataBuilder("Sub2ApiPreviewBoundary").contentTypeHeader());
            return new BuiltHttpRequest(built.method(), built.url(), Map.copyOf(headers), "");
        }
        String path = video ? "/videos/generations" : "/images/generations";
        String body = requestBody(command.model(), command.task(), video);
        return requestFactory.build(
                "POST",
                command.provider().getBaseUrl(),
                path,
                forceBearer(command.provider()),
                command.task(),
                command.credential(),
                body);
    }

    @Override
    public BuiltHttpRequest buildQueryRequest(MediaQueryCommand command) {
        String media = mediaOf(command.model(), command.task());
        Platform platform = requirePlatform(command.provider());
        requireCredential(command.credential());
        requireV1Base(command.provider().getBaseUrl());
        if (command.task().getProviderTaskId() == null || command.task().getProviderTaskId().isBlank()) {
            throw new MediaProviderException("GENERATION_PROVIDER_QUERY_PATH_MISSING", "查询缺少上游任务 ID");
        }
        String path;
        if ("IMAGE".equals(media)) {
            path = "/images/tasks/{{providerTaskId}}";
        } else if ("VIDEO".equals(media) && platform == Platform.GROK) {
            path = "/videos/{{providerTaskId}}";
        } else {
            throw new MediaProviderException("GENERATION_MEDIA_UNSUPPORTED", "该平台没有可轮询的媒体任务");
        }
        return requestFactory.build(
                "GET",
                command.provider().getBaseUrl(),
                path,
                forceBearer(command.provider()),
                command.task(),
                command.credential(),
                null);
    }

    @Override
    public BuiltHttpRequest buildCancelRequest(MediaCancelCommand command) {
        throw new MediaProviderException("GENERATION_PROVIDER_CANCEL_UNSUPPORTED", "Sub2API 媒体协议没有可用的取消接口");
    }

    @Override
    public MediaProviderResult parseResponse(String mappingJson, int httpStatus, String rawBody) {
        return parse(httpStatus, rawBody, "", null);
    }

    @Override
    public MediaProviderResult submit(MediaSubmitCommand command) {
        int timeoutMs = timeoutMs(command.provider());
        PreparedSubmit prepared = prepareSubmit(command, timeoutMs);
        return execute(prepared.request(), prepared.payload(), timeoutMs, command.credential());
    }

    @Override
    public MediaProviderResult query(MediaQueryCommand command) {
        return execute(buildQueryRequest(command), null, timeoutMs(command.provider()), command.credential());
    }

    @Override
    public MediaProviderResult cancel(MediaCancelCommand command) {
        buildCancelRequest(command);
        throw new MediaProviderException("GENERATION_PROVIDER_CANCEL_UNSUPPORTED", "Sub2API 媒体协议没有可用的取消接口");
    }

    private PreparedSubmit prepareSubmit(MediaSubmitCommand command, int timeoutMs) {
        String media = mediaOf(command.model(), command.task());
        if ("VIDEO".equals(media)) {
            return new PreparedSubmit(buildSubmitMetadata(command, null), null);
        }
        JsonNode params = readParams(command.task().getParamsJson());
        List<String> imageRefs = extractImageRefs(params);
        if (imageRefs.isEmpty()) {
            return new PreparedSubmit(buildSubmitMetadata(command, null), null);
        }
        MultipartFormDataBuilder multipart = new MultipartFormDataBuilder();
        BuiltHttpRequest request = buildSubmitMetadata(command, multipart.contentTypeHeader());
        multipart.addText("model", command.model().getCode() == null ? "" : command.model().getCode());
        multipart.addText("prompt", command.task().getPrompt() == null ? "" : command.task().getPrompt());
        for (String name : new String[] {"n", "size", "quality", "output_format", "background", "style", "aspect_ratio", "resolution"}) {
            JsonNode value = params.get(name);
            if (value == null || value.isNull()) {
                continue;
            }
            if ("n".equals(name) && value.isNumber()) {
                multipart.addText(name, String.valueOf(value.asInt()));
            } else if (value.isTextual() && !value.asText().isBlank()) {
                multipart.addText(name, value.asText().trim());
            }
        }
        String fieldName = imageRefs.size() > 1 ? "image[]" : "image";
        for (String ref : imageRefs) {
            LoadedImage loaded = loadImageAttachment(ref, timeoutMs);
            multipart.addFile(fieldName, loaded.filename(), loaded.mimeType(), loaded.bytes());
        }
        String maskRef = firstText(params, "/mask_url", "/mask");
        if (maskRef != null) {
            LoadedImage mask = loadImageAttachment(maskRef, timeoutMs);
            multipart.addFile("mask", mask.filename(), mask.mimeType(), mask.bytes());
        }
        return new PreparedSubmit(request, multipart.build());
    }

    private MediaProviderResult execute(BuiltHttpRequest built, byte[] rawPayload, int timeoutMs, String credential) {
        try {
            String method = built.method().toUpperCase(Locale.ROOT);
            byte[] requestPayload = "GET".equals(method) || "DELETE".equals(method)
                    ? null
                    : (rawPayload != null
                            ? rawPayload
                            : (built.body() == null ? null : built.body().getBytes(StandardCharsets.UTF_8)));
            try (PinnedGenerationHttpClient.PinnedHttpResponse response = httpClient.exchangeBytes(
                    method, URI.create(built.url()), built.headers(), requestPayload, timeoutMs)) {
            boolean largeImageBody = allowsLargeImageBody(built.url());
            int limit = largeImageBody ? MAX_IMAGE_HTTP_BYTES : Math.max(1024, properties.getMaxRawJsonChars());
            byte[] payload;
            try (InputStream responseBody = response.body()) {
                if (largeImageBody && declaredLengthExceeds(response, limit)) {
                    payload = null;
                } else {
                    payload = readBody(responseBody, limit, largeImageBody);
                }
            }
            if (payload == null) {
                String mapped = response.statusCode() >= 200 && response.statusCode() < 300 ? null : "FAILED";
                return result(mapped, null, null, "GENERATION_RESPONSE_TOO_LARGE",
                        "上游响应超过可保存的大小", List.of(), response.statusCode(), ProviderResponseParser.stripQuery(built.url()));
            }
            return materializeProviderVideos(
                    parse(response.statusCode(), new String(payload, StandardCharsets.UTF_8), built.url(), credential),
                    built.url(),
                    credential,
                    timeoutMs);
            }
        } catch (MediaProviderException ex) {
            throw ex.getCause() == null ? ex : new MediaProviderException(ex.getCode(), ex.getMessage());
        } catch (Exception ex) {
            throw new MediaProviderException("GENERATION_PROVIDER_REQUEST_FAILED", "上游请求失败");
        }
    }

    MediaProviderResult parse(int httpStatus, String rawBody, String requestUrl, String credential) {
        String safeUrl = ProviderResponseParser.stripQuery(requestUrl);
        String unmappedStatus = httpStatus >= 200 && httpStatus < 300 ? null : "FAILED";
        if (!looksLikeJson(rawBody)) {
            return result(unmappedStatus, null, null, "GENERATION_BINARY_CONTENT_UNSUPPORTED",
                    "上游返回了非 JSON 内容，当前只保存 status 里的 URL", List.of(), httpStatus, safeUrl);
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (Exception ex) {
            return result(unmappedStatus, null, null, "GENERATION_BINARY_CONTENT_UNSUPPORTED",
                    "上游返回了非 JSON 内容，当前只保存 status 里的 URL", List.of(), httpStatus, safeUrl);
        }
        if (!root.isObject()) {
            return result(unmappedStatus, null, null, "PROVIDER_RESPONSE_UNMAPPED", "上游响应缺少可映射字段", List.of(), httpStatus, safeUrl);
        }
        if (httpStatus < 200 || httpStatus >= 300) {
            String message = safeText(firstText(root, "/error/message", "/error"), credential);
            if (message == null) {
                message = "上游 HTTP " + httpStatus;
            }
            String code = firstText(root, "/error/type", "/error/code");
            if (code == null || ProviderResponseParser.containsCredential(code, credential)) {
                code = "PROVIDER_HTTP_" + httpStatus;
            }
            return result("FAILED", clipId(firstText(root, "/request_id", "/id")), clipStatus(firstText(root, "/status")),
                    ProviderResponseParser.clip(code, ProviderResponseParser.ERROR_CODE_MAX), message, List.of(), httpStatus, safeUrl);
        }
        if (isImageTask(root)) {
            return parseImageTask(root, httpStatus, safeUrl, credential);
        }
        if (root.path("data").isArray()) {
            return parseImage(root, httpStatus, safeUrl, credential);
        }
        return parseVideo(root, httpStatus, safeUrl, credential);
    }

    private MediaProviderResult parseImage(JsonNode root, int httpStatus, String safeUrl, String credential) {
        return finishImages(collectImages(root, credential), null, null, httpStatus, safeUrl, "上游未返回可用图像 URL");
    }

    private MediaProviderResult parseImageTask(JsonNode root, int httpStatus, String safeUrl, String credential) {
        String taskId = clipId(firstText(root, "/task_id", "/id"));
        String status = firstText(root, "/status");
        String kind = classifyStatus(status);
        if ("SUCCEEDED".equals(kind)) {
            return finishImages(collectImages(root, credential), taskId, status, httpStatus, safeUrl,
                    "图像已完成但没有可保存的 URL");
        }
        if ("RUNNING".equals(kind) || (kind == null && taskId != null)) {
            return unresolvedStatus(kind, status, taskId, httpStatus, safeUrl);
        }
        if ("FAILED".equals(kind)) {
            String message = safeText(firstText(root, "/error/message", "/error"), credential);
            return result("FAILED", taskId, clipStatus(status), "GENERATION_PROVIDER_FAILED",
                    message == null ? "图像生成失败" : message, List.of(), httpStatus, safeUrl);
        }
        if ("CANCELLED".equals(kind)) {
            return result("CANCELLED", taskId, clipStatus(status), null, null, List.of(), httpStatus, safeUrl);
        }
        return result(null, taskId, clipStatus(status), "PROVIDER_RESPONSE_UNMAPPED", "上游响应缺少可映射字段", List.of(), httpStatus, safeUrl);
    }

    private MediaProviderResult parseVideo(JsonNode root, int httpStatus, String safeUrl, String credential) {
        String requestId = clipId(firstText(root, "/request_id", "/id", "/video/request_id"));
        String status = firstText(root, "/status");
        Integer durationMs = durationMs(root.path("video").path("duration"));
        String kind = classifyStatus(status);
        if ("SUCCEEDED".equals(kind)) {
            String url = resolveVideoAssetUrl(root, safeUrl, credential);
            if (url == null) {
                return result("FAILED", requestId, clipStatus(status), "GENERATION_ASSET_URL_MISSING",
                        "视频已完成但没有可保存的 video.url", List.of(), httpStatus, safeUrl);
            }
            return result("SUCCEEDED", requestId, clipStatus(status), null, null,
                    List.of(new MediaAssetDraft(url, "video/mp4", null, null, durationMs)), httpStatus, safeUrl);
        }
        if ("RUNNING".equals(kind) || (kind == null && requestId != null)) {
            return unresolvedStatus(kind, status, requestId, httpStatus, safeUrl);
        }
        if ("FAILED".equals(kind)) {
            String message = safeText(firstText(root, "/error/message", "/error"), credential);
            return result("FAILED", requestId, clipStatus(status), "GENERATION_PROVIDER_FAILED",
                    message == null ? "视频生成失败" : message, List.of(), httpStatus, safeUrl);
        }
        if ("CANCELLED".equals(kind)) {
            return result("CANCELLED", requestId, clipStatus(status), null, null, List.of(), httpStatus, safeUrl);
        }
        return result(null, null, clipStatus(status), "PROVIDER_RESPONSE_UNMAPPED", "上游响应缺少可映射字段", List.of(), httpStatus, safeUrl);
    }

    private String requestBody(GenerationModelEntity model, GenerationTaskEntity task, boolean video) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", model.getCode() == null ? "" : model.getCode());
        body.put("prompt", task.getPrompt() == null ? "" : task.getPrompt());
        JsonNode params = readParams(task.getParamsJson());
        String[] names = video
                ? new String[] {"duration", "aspect_ratio", "resolution"}
                : new String[] {"n", "size", "quality", "output_format", "background", "style", "aspect_ratio", "resolution"};
        for (String name : names) {
            JsonNode value = params.get(name);
            if (value == null || value.isNull()) {
                continue;
            }
            if (("n".equals(name) || "duration".equals(name)) && value.isNumber()) {
                body.put(name, value.asInt());
            } else if (value.isTextual() && !value.asText().isBlank()) {
                body.put(name, value.asText().trim());
            }
        }
        if (video) {
            copyVideoImageRefs(body, params);
        }
        try {
            return objectMapper.writeValueAsString(body);
        } catch (Exception ex) {
            throw new MediaProviderException("GENERATION_JSON_INVALID", "请求体无法序列化");
        }
    }

    private void copyVideoImageRefs(ObjectNode body, JsonNode params) {
        JsonNode image = params.get("image");
        if (image == null || image.isNull()) {
            image = params.get("image_url");
        }
        if (image != null && !image.isNull()) {
            body.set("image", normalizeImageRef(image));
        }
        for (String field : new String[] {"images", "reference_images"}) {
            JsonNode normalized = normalizeImageRef(params.get(field));
            if (normalized == null || normalized.isNull() || (normalized.isArray() && normalized.isEmpty())) {
                continue;
            }
            body.set(field, normalized);
        }
    }

    private JsonNode normalizeImageRef(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isTextual()) {
            String url = resolveVideoImageRefUrl(value.asText());
            ObjectNode object = objectMapper.createObjectNode();
            object.put("url", url);
            return object;
        }
        if (value.isArray()) {
            var array = objectMapper.createArrayNode();
            for (JsonNode item : value) {
                JsonNode normalized = normalizeImageRef(item);
                if (normalized != null) {
                    array.add(normalized);
                }
            }
            return array;
        }
        if (!value.isObject()) {
            return null;
        }
        String url = resolveVideoImageRefUrl(firstText(value, "/url", "/image_url", "/image_url/url"));
        if (url == null) {
            throw new MediaProviderException("GENERATION_IMAGE_REFERENCE_INVALID", "图像引用缺少 HTTP(S) URL");
        }
        ObjectNode object = objectMapper.createObjectNode();
        object.put("url", url);
        return object;
    }

    private List<String> extractImageRefs(JsonNode params) {
        LinkedHashSet<String> refs = new LinkedHashSet<>();
        collectImageRefs(params.get("image_url"), refs);
        collectImageRefs(params.get("image"), refs);
        collectImageRefs(params.get("reference_images"), refs);
        collectImageRefs(params.get("images"), refs);
        if (refs.size() > 4) {
            throw new MediaProviderException("GENERATION_IMAGE_REFERENCE_INVALID", "最多支持 4 张参考图");
        }
        return List.copyOf(refs);
    }

    private void collectImageRefs(JsonNode value, LinkedHashSet<String> refs) {
        if (value == null || value.isNull()) {
            return;
        }
        if (value.isTextual()) {
            String trimmed = value.asText().trim();
            if (!trimmed.isEmpty()) {
                refs.add(trimmed);
            }
            return;
        }
        if (value.isArray()) {
            for (JsonNode item : value) {
                collectImageRefs(item, refs);
            }
            return;
        }
        if (value.isObject()) {
            String url = firstText(value, "/url", "/image_url", "/image_url/url");
            if (url != null && !url.isBlank()) {
                refs.add(url.trim());
            }
        }
    }

    private LoadedImage loadImageAttachment(String ref, int timeoutMs) {
        if (ref == null || ref.isBlank()) {
            throw new MediaProviderException("GENERATION_IMAGE_REFERENCE_INVALID", "参考图地址不能为空");
        }
        String trimmed = ref.trim();
        if (PublicUploadStorage.isPublicUploadUrl(trimmed)) {
            try {
                PublicUploadStorage.StoredUploadBytes stored = uploads.readPublicUploadImage(trimmed);
                return new LoadedImage(stored.bytes(), stored.filename(), stored.mimeType());
            } catch (PublicUploadException ex) {
                throw new MediaProviderException("GENERATION_IMAGE_REFERENCE_INVALID", ex.getMessage());
            }
        }
        String safe = httpImageRef(trimmed);
        try (PinnedGenerationHttpClient.PinnedHttpResponse response = httpClient.exchangeBytes(
                "GET", URI.create(safe), Map.of("Accept", "image/*"), null, Math.max(1_000, timeoutMs));
                InputStream body = response.body()) {
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new MediaProviderException("GENERATION_IMAGE_REFERENCE_INVALID", "无法获取参考图");
            }
            byte[] bytes = readCapped(body, (int) PublicUploadStorage.ADMIN_MAX_BYTES);
            if (bytes == null || bytes.length == 0) {
                throw new MediaProviderException("GENERATION_IMAGE_REFERENCE_INVALID", "参考图为空或超过 5MB");
            }
            String ext = PublicUploadStorage.sniffImageExtension(bytes);
            if (ext == null) {
                throw new MediaProviderException("GENERATION_IMAGE_REFERENCE_INVALID", "参考图仅支持 png/jpeg/webp/gif");
            }
            return new LoadedImage(bytes, "reference." + ext, PublicUploadStorage.mimeForExtension(ext));
        } catch (MediaProviderException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new MediaProviderException("GENERATION_IMAGE_REFERENCE_INVALID", "无法下载参考图");
        }
    }

    private String resolveVideoImageRefUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new MediaProviderException("GENERATION_IMAGE_REFERENCE_INVALID", "图像引用不能为空");
        }
        String trimmed = raw.trim();
        if (PublicUploadStorage.isPublicUploadUrl(trimmed)) {
            PublicUploadStorage.StoredUploadBytes stored;
            try {
                stored = uploads.readPublicUploadImage(trimmed);
            } catch (PublicUploadException ex) {
                throw new MediaProviderException("GENERATION_IMAGE_REFERENCE_INVALID", ex.getMessage());
            }
            String base = properties.getPublicAssetBaseUrl();
            if (base != null && !base.isBlank()) {
                String normalizedBase = base.trim();
                while (normalizedBase.endsWith("/")) {
                    normalizedBase = normalizedBase.substring(0, normalizedBase.length() - 1);
                }
                String publicUrl = normalizedBase + trimmed;
                urlGuard.requireSafeHttpUrl(publicUrl);
                return publicUrl;
            }
            return "data:" + stored.mimeType() + ";base64," + Base64.getEncoder().encodeToString(stored.bytes());
        }
        return httpImageRef(trimmed);
    }

    private ImageAssets collectImages(JsonNode root, String credential) {
        ImageAssets bucket = new ImageAssets();
        JsonNode data = root.path("result").path("data");
        if (!data.isArray()) {
            data = root.path("data");
        }
        if (data.isArray()) {
            for (JsonNode item : data) {
                if (bucket.failed()) {
                    break;
                }
                absorbImageItem(item, credential, bucket);
            }
        }
        if (!bucket.failed() && bucket.assets.isEmpty()) {
            absorbImageUrl(root.path("image_url").asText(null), null, credential, bucket);
        }
        return bucket;
    }

    private void absorbImageItem(JsonNode item, String credential, ImageAssets bucket) {
        String url = item.path("url").asText(null);
        if (acceptableAssetUrl(url, credential)) {
            addImageUrl(bucket, url, item.path("mimeType").asText(null));
            return;
        }
        if (item.hasNonNull("b64_json") && item.path("b64_json").isTextual() && !item.path("b64_json").asText("").isBlank()) {
            storeInlineImage(item.path("b64_json").asText(), bucket);
            return;
        }
        if (url != null && !url.isBlank()) {
            bucket.fail("GENERATION_ASSET_INLINE_UNSUPPORTED", "上游只返回了 data URL，当前不保存内联文本");
        }
    }

    private void absorbImageUrl(String url, String mime, String credential, ImageAssets bucket) {
        if (url == null || url.isBlank()) {
            return;
        }
        if (acceptableAssetUrl(url, credential)) {
            addImageUrl(bucket, url, mime);
            return;
        }
        bucket.fail("GENERATION_ASSET_INLINE_UNSUPPORTED", "上游只返回了 data URL，当前不保存内联文本");
    }

    private void addImageUrl(ImageAssets bucket, String url, String mime) {
        String normalized = url.trim();
        for (MediaAssetDraft asset : bucket.assets) {
            if (normalized.equals(asset.url())) {
                return;
            }
        }
        bucket.assets.add(new MediaAssetDraft(normalized, clipMime(mime), null, null, null));
    }

    private void storeInlineImage(String encoded, ImageAssets bucket) {
        String compact = compactBase64(encoded);
        if (compact == null) {
            bucket.fail("GENERATION_ASSET_DECODE_FAILED", "上游图像数据无法解码");
            return;
        }
        int estimated = compact.length() / 4 * 3;
        if (estimated > PublicUploadStorage.GENERATED_MAX_BYTES) {
            bucket.fail("GENERATION_ASSET_TOO_LARGE", "图像超过可保存的大小");
            return;
        }
        final byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(compact);
        } catch (IllegalArgumentException ex) {
            bucket.fail("GENERATION_ASSET_DECODE_FAILED", "上游图像数据无法解码");
            return;
        }
        try {
            StoredPublicUpload stored = uploads.storeGeneratedImage(decoded);
            bucket.files.add(stored.file());
            bucket.assets.add(new MediaAssetDraft(stored.publicUrl(), clipMime(stored.mimeType()), null, null, null));
        } catch (PublicUploadException ex) {
            bucket.fail(mapUploadCode(ex.getCode()), ex.getMessage());
        }
    }

    private MediaProviderResult finishImages(
            ImageAssets bucket, String taskId, String status, int httpStatus, String safeUrl, String missingMessage) {
        if (bucket.failed()) {
            bucket.discard(uploads);
            return result("FAILED", taskId, clipStatus(status), bucket.errorCode, bucket.errorMessage, List.of(), httpStatus, safeUrl);
        }
        if (bucket.assets.isEmpty()) {
            return result("FAILED", taskId, clipStatus(status), "GENERATION_ASSET_URL_MISSING", missingMessage, List.of(), httpStatus, safeUrl);
        }
        return result("SUCCEEDED", taskId, clipStatus(status), null, null, List.copyOf(bucket.assets), httpStatus, safeUrl);
    }

    private static String compactBase64(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        StringBuilder compact = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') {
                continue;
            }
            if (!isBase64Char(c)) {
                return null;
            }
            compact.append(c);
        }
        if (compact.length() == 0 || compact.length() % 4 != 0) {
            return null;
        }
        return compact.toString();
    }

    private static boolean isBase64Char(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                || c == '+' || c == '/' || c == '=';
    }

    private static String mapUploadCode(String code) {
        return switch (code) {
            case "PUBLIC_UPLOAD_TOO_LARGE" -> "GENERATION_ASSET_TOO_LARGE";
            case "PUBLIC_UPLOAD_TYPE_UNSUPPORTED" -> "GENERATION_ASSET_TYPE_UNSUPPORTED";
            case "PUBLIC_UPLOAD_EMPTY" -> "GENERATION_ASSET_DECODE_FAILED";
            default -> "GENERATION_ASSET_STORE_FAILED";
        };
    }

    private static void requireCapability(Platform platform, String media, String executionMode) {
        if (!"ASYNC".equals(executionMode)) {
            throw new MediaProviderException("GENERATION_EXECUTION_MODE_UNSUPPORTED", "SUB2API_MEDIA 必须使用 ASYNC 供应商");
        }
        if ("VIDEO".equals(media)) {
            if (platform != Platform.GROK) {
                throw new MediaProviderException("GENERATION_MEDIA_UNSUPPORTED", "OpenAI 平台只支持图像");
            }
            return;
        }
        if (!"IMAGE".equals(media)) {
            throw new MediaProviderException("GENERATION_MEDIA_UNSUPPORTED", "不支持的媒体类型");
        }
    }

    private static void requireCredential(String credential) {
        if (credential == null || credential.isBlank()) {
            throw new MediaProviderException("GENERATION_PROVIDER_CREDENTIAL_MISSING", "SUB2API_MEDIA 需要 Bearer 凭据");
        }
    }

    private static GenerationProviderEntity forceBearer(GenerationProviderEntity provider) {
        if (provider.getAuthType() != null && "BEARER".equalsIgnoreCase(provider.getAuthType())) {
            return provider;
        }
        GenerationProviderEntity copy = new GenerationProviderEntity();
        copy.setAuthType("BEARER");
        copy.setBaseUrl(provider.getBaseUrl());
        copy.setExtraConfigJson(provider.getExtraConfigJson());
        return copy;
    }

    private static boolean isImageTask(JsonNode root) {
        if (root.has("video")) {
            return false;
        }
        String object = root.path("object").asText("");
        if (object.startsWith("image.")) {
            return true;
        }
        if (root.hasNonNull("image_url") || root.has("result")) {
            return true;
        }
        return root.has("task_id") && !root.has("request_id");
    }

    private static String classifyStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        String value = status.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        return switch (value) {
            case "pending", "processing", "queued", "queueing", "running", "in_progress", "submitted", "accepted" -> "RUNNING";
            case "done", "completed", "complete", "succeeded", "success", "successful" -> "SUCCEEDED";
            case "failed", "failure", "error", "expired" -> "FAILED";
            case "cancelled", "canceled" -> "CANCELLED";
            default -> null;
        };
    }

    private String httpImageRef(String url) {
        if (!acceptableAssetUrl(url, null)) {
            throw new MediaProviderException("GENERATION_IMAGE_REFERENCE_INVALID", "图像引用必须是有效的 HTTP(S) URL");
        }
        String trimmed = url.trim();
        urlGuard.requireSafeHttpUrl(trimmed);
        return trimmed;
    }

    private MediaProviderResult unresolvedStatus(String kind, String status, String taskId, int httpStatus, String safeUrl) {
        if ("RUNNING".equals(kind)) {
            return result("RUNNING", taskId, clipStatus(status), null, null, List.of(), httpStatus, safeUrl);
        }
        if (taskId != null && (status == null || status.isBlank())) {
            if (isSubmitRequest(safeUrl)) {
                return result("RUNNING", taskId, clipStatus(status), null, null, List.of(), httpStatus, safeUrl);
            }
            return result("FAILED", taskId, clipStatus(status), "GENERATION_PROVIDER_STATUS_UNKNOWN",
                    "上游未返回任务状态", List.of(), httpStatus, safeUrl);
        }
        return result("FAILED", taskId, clipStatus(status), "GENERATION_PROVIDER_STATUS_UNKNOWN",
                "上游状态无法识别", List.of(), httpStatus, safeUrl);
    }

    private static boolean isSubmitRequest(String safeUrl) {
        return safeUrl != null && (safeUrl.endsWith("/videos/generations")
                || safeUrl.endsWith("/images/generations")
                || safeUrl.endsWith("/images/edits")
                || safeUrl.endsWith("/images/generations/async"));
    }

    private static void requireV1Base(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new MediaProviderException("GENERATION_PROVIDER_BASE_URL_INVALID", "Sub2API base URL 必须包含 /v1");
        }
        String value = baseUrl.trim();
        int query = value.indexOf('?');
        if (query >= 0) {
            value = value.substring(0, query);
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (!value.toLowerCase(Locale.ROOT).endsWith("/v1")) {
            throw new MediaProviderException("GENERATION_PROVIDER_BASE_URL_INVALID", "Sub2API base URL 必须包含 /v1");
        }
    }

    private Platform requirePlatform(GenerationProviderEntity provider) {
        JsonNode extra;
        try {
            String raw = provider.getExtraConfigJson();
            extra = objectMapper.readTree(raw == null || raw.isBlank() ? "{}" : raw);
        } catch (Exception ex) {
            throw new MediaProviderException("GENERATION_PROTOCOL_UNSUPPORTED", "extraConfig 无法解析");
        }
        String platform = extra.path("platform").asText("");
        if ("openai".equalsIgnoreCase(platform)) {
            return Platform.OPENAI;
        }
        if ("grok".equalsIgnoreCase(platform)) {
            return Platform.GROK;
        }
        throw new MediaProviderException("GENERATION_PROTOCOL_UNSUPPORTED", "SUB2API_MEDIA 需要 extraConfig.platform=openai 或 grok");
    }

    private JsonNode readParams(String raw) {
        try {
            JsonNode node = objectMapper.readTree(raw == null || raw.isBlank() ? "{}" : raw);
            return node.isObject() ? node : objectMapper.createObjectNode();
        } catch (Exception ex) {
            throw new MediaProviderException("GENERATION_JSON_INVALID", "任务参数无法解析");
        }
    }

    private static String mediaOf(GenerationModelEntity model, GenerationTaskEntity task) {
        String media = task.getMediaType();
        if (media == null || media.isBlank()) {
            media = model.getMediaType();
        }
        return media == null ? "" : media.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean looksLikeJson(String raw) {
        if (raw == null) {
            return false;
        }
        String trimmed = raw.trim();
        return trimmed.startsWith("{") || trimmed.startsWith("[");
    }

    private static boolean acceptableAssetUrl(String url, String credential) {
        if (url == null) {
            return false;
        }
        String value = url.trim();
        if (value.length() < 8 || value.length() > 1024) {
            return false;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.startsWith("data:") || lower.startsWith("javascript:") || lower.startsWith("file:")) {
            return false;
        }
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            return false;
        }
        if (value.indexOf(' ') >= 0 || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0 || value.indexOf('\\') >= 0) {
            return false;
        }
        if (ProviderResponseParser.containsCredential(value, credential)) {
            return false;
        }
        try {
            URI uri = URI.create(value);
            return uri.getUserInfo() == null && uri.getHost() != null && !uri.getHost().isBlank();
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private String resolveVideoAssetUrl(JsonNode root, String safeUrl, String credential) {
        String primary = firstText(root, "/video/url");
        String resolved = acceptVideoAssetUrl(primary, safeUrl, credential);
        if (resolved != null) {
            return resolved;
        }
        String secondary = firstText(root, "/video_url");
        if (secondary == null || secondary.equals(primary)) {
            return null;
        }
        return acceptVideoAssetUrl(secondary, safeUrl, credential);
    }

    private MediaProviderResult materializeProviderVideos(
            MediaProviderResult parsed, String requestUrl, String credential, int timeoutMs) {
        if (parsed == null || !"SUCCEEDED".equals(parsed.mappedStatus())
                || parsed.assets() == null || parsed.assets().isEmpty()) {
            return parsed;
        }
        List<MediaAssetDraft> stored = new ArrayList<>();
        List<Path> files = new ArrayList<>();
        try {
            for (MediaAssetDraft asset : parsed.assets()) {
                if (asset == null || !isProviderVideoContent(asset.url(), requestUrl, parsed.providerTaskId())) {
                    stored.add(asset);
                    continue;
                }
                byte[] video = downloadProviderVideo(asset.url(), credential, timeoutMs);
                StoredPublicUpload saved = uploads.storeGeneratedVideo(video);
                files.add(saved.file());
                stored.add(new MediaAssetDraft(
                        saved.publicUrl(), saved.mimeType(), asset.width(), asset.height(), asset.durationMs()));
            }
            if (stored.equals(parsed.assets())) {
                return parsed;
            }
            return new MediaProviderResult(
                    parsed.mappedStatus(),
                    parsed.providerTaskId(),
                    parsed.providerStatus(),
                    parsed.errorCode(),
                    parsed.errorMessage(),
                    List.copyOf(stored),
                    parsed.extras(),
                    parsed.httpStatus(),
                    parsed.requestUrl(),
                    parsed.sanitizedRequestBody());
        } catch (PublicUploadException ex) {
            files.forEach(uploads::deleteQuietly);
            return failedAssets(parsed, mapUploadCode(ex.getCode()), ex.getMessage());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            files.forEach(uploads::deleteQuietly);
            return failedAssets(parsed, "GENERATION_ASSET_FETCH_FAILED", "视频内容无法下载");
        } catch (Exception ex) {
            files.forEach(uploads::deleteQuietly);
            return failedAssets(parsed, "GENERATION_ASSET_FETCH_FAILED", "视频内容无法下载");
        }
    }

    private MediaProviderResult failedAssets(MediaProviderResult parsed, String code, String message) {
        return new MediaProviderResult(
                "FAILED",
                parsed.providerTaskId(),
                parsed.providerStatus(),
                code,
                message,
                List.of(),
                parsed.extras(),
                parsed.httpStatus(),
                parsed.requestUrl(),
                parsed.sanitizedRequestBody());
    }

    private byte[] downloadProviderVideo(String url, String credential, int timeoutMs) throws Exception {
        if (credential == null || credential.isBlank() || ProviderResponseParser.containsCredential(url, credential)) {
            throw new java.io.IOException("credential");
        }
        if (!urlGuard.isSafeAssetUrl(url)) {
            throw new java.io.IOException("unsafe");
        }
        try (PinnedGenerationHttpClient.PinnedHttpResponse response = httpClient.exchange(
                "GET",
                URI.create(url),
                Map.of("Authorization", "Bearer " + credential, "Accept", "video/mp4"),
                null,
                Math.max(1_000, timeoutMs));
                InputStream body = response.body()) {
            if (response.statusCode() != 200) {
                throw new java.io.IOException("status");
            }
            int limit = (int) Math.min(Integer.MAX_VALUE, PublicUploadStorage.GENERATED_VIDEO_MAX_BYTES);
            byte[] payload = readCapped(body, limit);
            if (payload == null) {
                throw new PublicUploadException("PUBLIC_UPLOAD_TOO_LARGE", "视频超过可保存的大小");
            }
            return payload;
        }
    }

    private static boolean isProviderVideoContent(String assetUrl, String requestUrl, String providerTaskId) {
        if (assetUrl == null || requestUrl == null || providerTaskId == null || providerTaskId.isBlank()
                || providerTaskId.indexOf('/') >= 0 || providerTaskId.indexOf('\\') >= 0) {
            return false;
        }
        try {
            URI asset = URI.create(assetUrl);
            URI request = URI.create(ProviderResponseParser.stripQuery(requestUrl));
            if (asset.getUserInfo() != null || request.getUserInfo() != null || asset.getHost() == null || request.getHost() == null) {
                return false;
            }
            if (asset.getScheme() == null || !asset.getScheme().equalsIgnoreCase(request.getScheme())
                    || !asset.getHost().equalsIgnoreCase(request.getHost())
                    || normalizedPort(asset) != normalizedPort(request)) {
                return false;
            }
            return ("/v1/videos/" + providerTaskId + "/content").equals(asset.getRawPath());
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static int normalizedPort(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        if ("https".equalsIgnoreCase(uri.getScheme())) {
            return 443;
        }
        if ("http".equalsIgnoreCase(uri.getScheme())) {
            return 80;
        }
        return -1;
    }

    private static byte[] readCapped(InputStream in, int limit) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) >= 0) {
            if (read > limit - total) {
                return null;
            }
            out.write(buffer, 0, read);
            total += read;
        }
        return out.toByteArray();
    }

    private String acceptVideoAssetUrl(String raw, String safeUrl, String credential) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if (isAbsoluteHttpUrl(value)) {
            return acceptableAssetUrl(value, credential) ? value : null;
        }
        String resolved = resolveProviderVideoPath(value, safeUrl, credential);
        if (resolved == null || !acceptableAssetUrl(resolved, credential) || !urlGuard.isSafeAssetUrl(resolved)) {
            return null;
        }
        return resolved;
    }

    /**
     * Grok video completion returns a provider-relative content path such as
     * {@code /v1/videos/{id}/content}. Anchor only that path to the provider origin.
     * Protocol-relative URLs and other hosts stay rejected.
     */
    private static String resolveProviderVideoPath(String raw, String safeUrl, String credential) {
        if (raw == null || !raw.startsWith("/") || raw.startsWith("//") || raw.contains("://")) {
            return null;
        }
        if (ProviderResponseParser.containsCredential(raw, credential)) {
            return null;
        }
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c <= ' ' || c == '\\') {
                return null;
            }
        }
        URI request;
        URI reference;
        try {
            request = URI.create(safeUrl);
            reference = URI.create(raw).normalize();
        } catch (IllegalArgumentException ex) {
            return null;
        }
        if (reference.isAbsolute() || reference.getHost() != null || reference.getUserInfo() != null) {
            return null;
        }
        String scheme = request.getScheme();
        String host = request.getHost();
        String path = reference.getRawPath();
        if (scheme == null || host == null || host.isBlank() || request.getUserInfo() != null) {
            return null;
        }
        if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
            return null;
        }
        if (path == null || !path.startsWith("/v1/") || path.startsWith("//") || indexOfV1(request.getPath()) < 0) {
            return null;
        }
        try {
            URI resolved = new URI(scheme, null, host, request.getPort(), path, reference.getRawQuery(), null);
            if (resolved.getUserInfo() != null || resolved.getHost() == null
                    || !host.equalsIgnoreCase(resolved.getHost())
                    || !scheme.equalsIgnoreCase(resolved.getScheme())) {
                return null;
            }
            String value = resolved.toString();
            if (ProviderResponseParser.containsCredential(value, credential)) {
                return null;
            }
            return value;
        } catch (java.net.URISyntaxException ex) {
            return null;
        }
    }

    private static boolean isAbsoluteHttpUrl(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    private static int indexOfV1(String path) {
        if (path == null) {
            return -1;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        int from = 0;
        while (from < lower.length()) {
            int index = lower.indexOf("/v1", from);
            if (index < 0) {
                return -1;
            }
            int end = index + 3;
            if (end == lower.length() || lower.charAt(end) == '/') {
                return index;
            }
            from = end;
        }
        return -1;
    }

    private static Integer durationMs(JsonNode duration) {
        if (duration == null || !duration.isNumber()) {
            return null;
        }
        long seconds = duration.asLong();
        if (seconds <= 0 || seconds > 3600) {
            return null;
        }
        return (int) (seconds * 1000);
    }

    private static String firstText(JsonNode root, String... pointers) {
        for (String pointer : pointers) {
            JsonNode node = root.at(pointer);
            if (node.isTextual() || node.isNumber()) {
                String text = node.asText();
                if (!text.isBlank()) {
                    return text.trim();
                }
            }
        }
        return null;
    }

    private static String safeText(String value, String credential) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (ProviderResponseParser.containsCredential(value, credential)) {
            return "上游返回了不可展示的错误信息";
        }
        return ProviderResponseParser.clip(value, ProviderResponseParser.ERROR_MESSAGE_MAX);
    }

    private static String clipId(String value) {
        return ProviderResponseParser.clip(value, ProviderResponseParser.PROVIDER_TASK_ID_MAX);
    }

    private static String clipStatus(String value) {
        return ProviderResponseParser.clip(value, ProviderResponseParser.PROVIDER_STATUS_MAX);
    }

    private static String clipMime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return ProviderResponseParser.clip(value.trim(), ProviderResponseParser.MIME_TYPE_MAX);
    }

    private MediaProviderResult result(
            String status,
            String providerTaskId,
            String providerStatus,
            String errorCode,
            String errorMessage,
            List<MediaAssetDraft> assets,
            int httpStatus,
            String safeUrl) {
        return new MediaProviderResult(
                status,
                providerTaskId,
                providerStatus,
                errorCode,
                errorMessage,
                assets,
                objectMapper.createObjectNode(),
                httpStatus,
                safeUrl,
                "{}");
    }

    private int timeoutMs(GenerationProviderEntity provider) {
        int leaseBound = Math.max(1_000, properties.getLeaseTimeoutSeconds() * 1_000 - 5_000);
        if (provider.getTimeoutMs() != null && provider.getTimeoutMs() > 0) {
            return Math.min(provider.getTimeoutMs(), Math.min(120_000, leaseBound));
        }
        return Math.min(properties.getHttpTimeoutMs(), leaseBound);
    }

    private static boolean allowsLargeImageBody(String url) {
        if (url == null) {
            return false;
        }
        String value = ProviderResponseParser.stripQuery(url).toLowerCase(Locale.ROOT);
        return value.contains("/images/generations")
                || value.contains("/images/edits")
                || value.contains("/images/tasks/");
    }

    private static boolean declaredLengthExceeds(PinnedGenerationHttpClient.PinnedHttpResponse response, int limit) {
        return response.firstHeader("Content-Length").map(value -> {
            try {
                return Long.parseLong(value.trim()) > limit;
            } catch (NumberFormatException ex) {
                return false;
            }
        }).orElse(false);
    }

    private static byte[] readBody(InputStream in, int limit, boolean failIfExceeded) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) >= 0) {
            if (total > limit - read) {
                if (failIfExceeded) {
                    return null;
                }
                int keep = limit - total;
                if (keep > 0) {
                    out.write(buffer, 0, keep);
                }
                return out.toByteArray();
            }
            out.write(buffer, 0, read);
            total += read;
        }
        return out.toByteArray();
    }

    private static final class ImageAssets {
        private final List<MediaAssetDraft> assets = new ArrayList<>();
        private final List<Path> files = new ArrayList<>();
        private String errorCode;
        private String errorMessage;

        private boolean failed() {
            return errorCode != null;
        }

        private void fail(String code, String message) {
            if (errorCode == null) {
                errorCode = code;
                errorMessage = message;
            }
        }

        private void discard(PublicUploadStorage storage) {
            for (Path file : files) {
                storage.deleteQuietly(file);
            }
            files.clear();
            assets.clear();
        }
    }

    private record PreparedSubmit(BuiltHttpRequest request, byte[] payload) {}

    private record LoadedImage(byte[] bytes, String filename, String mimeType) {}

    private enum Platform {
        OPENAI,
        GROK
    }
}
