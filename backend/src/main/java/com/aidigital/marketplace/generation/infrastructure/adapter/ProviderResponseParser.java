package com.aidigital.marketplace.generation.infrastructure.adapter;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

/**
 * Extracts only configured JSON pointers into domain fields. Unknown upstream
 * keys stay in extras and are never copied into status or asset URLs.
 */
public class ProviderResponseParser {

    private final ObjectMapper objectMapper;

    static final int PROVIDER_TASK_ID_MAX = 128;
    static final int PROVIDER_STATUS_MAX = 64;
    static final int ERROR_CODE_MAX = 64;
    static final int ERROR_MESSAGE_MAX = 500;
    static final int MIME_TYPE_MAX = 128;
    private static final int MIN_SECRET_LENGTH = 1;
    private static final String REDACTED = "***";
    private static final String HIDDEN_ERROR = "上游返回了不可展示的错误信息";

    public ProviderResponseParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public MediaProviderResult parse(String mappingJson, int httpStatus, String rawBody, String requestUrl, String sanitizedBody) {
        return parse(mappingJson, httpStatus, rawBody, requestUrl, sanitizedBody, null);
    }

    public MediaProviderResult parse(
            String mappingJson,
            int httpStatus,
            String rawBody,
            String requestUrl,
            String sanitizedBody,
            String credential) {
        JsonNode raw = readTree(rawBody);
        JsonNode mapping = readTree(mappingJson == null || mappingJson.isBlank() ? "{}" : mappingJson);
        String safeUrl = stripQuery(requestUrl);
        String safeBody = "{}";
        if (!mapping.isObject() || mapping.isEmpty()) {
            return MediaProviderResult.unmapped(httpStatus, safeUrl, safeBody, bounded(raw, credential));
        }

        String providerTaskId = clip(maskSecret(textAt(raw, mapping.path("providerTaskId").asText(null)), credential), PROVIDER_TASK_ID_MAX);
        String providerStatusRaw = textAt(raw, mapping.path("status").asText(null));
        String errorMessage = safeError(textAt(raw, mapping.path("errorMessage").asText(null)), credential);
        String errorCode = safeCode(textAt(raw, mapping.path("errorCode").asText(null)), credential);
        String mappedStatus = mapStatus(providerStatusRaw, mapping.path("statusMap"));
        String providerStatus = clip(maskSecret(providerStatusRaw, credential), PROVIDER_STATUS_MAX);
        List<MediaAssetDraft> assets = parseAssets(raw, mapping, credential);

        boolean hasMapped = providerTaskId != null || mappedStatus != null || !assets.isEmpty() || errorMessage != null;
        if (!hasMapped) {
            return MediaProviderResult.unmapped(httpStatus, safeUrl, safeBody, bounded(raw, credential));
        }
        if (httpStatus < 200 || httpStatus >= 300) {
            mappedStatus = "FAILED";
            if (errorCode == null) {
                errorCode = "PROVIDER_HTTP_" + httpStatus;
            }
            if (errorMessage == null) {
                errorMessage = "上游 HTTP " + httpStatus;
            }
        }
        return new MediaProviderResult(
                mappedStatus,
                providerTaskId,
                providerStatus,
                errorCode,
                errorMessage,
                assets,
                bounded(raw, credential),
                httpStatus,
                safeUrl,
                safeBody);
    }

    private List<MediaAssetDraft> parseAssets(JsonNode raw, JsonNode mapping, String credential) {
        String assetsPointer = mapping.path("assets").asText(null);
        if (assetsPointer == null || assetsPointer.isBlank()) {
            String singleUrl = textAt(raw, mapping.path("assetUrl").asText(null));
            if (singleUrl == null) {
                return List.of();
            }
            return List.of(new MediaAssetDraft(
                    maskSecret(singleUrl, credential),
                    clip(maskSecret(textAt(raw, mapping.path("assetMimeType").asText(null)), credential), MIME_TYPE_MAX),
                    null,
                    null,
                    null));
        }
        JsonNode node = at(raw, assetsPointer);
        if (node == null || node.isMissingNode() || node.isNull()) {
            return List.of();
        }
        String urlField = mapping.path("assetUrl").asText("url");
        String mimeField = mapping.path("assetMimeType").asText("mimeType");
        List<MediaAssetDraft> assets = new ArrayList<>();
        if (node.isTextual()) {
            assets.add(new MediaAssetDraft(maskSecret(node.asText(), credential), null, null, null, null));
            return assets;
        }
        if (node.isArray()) {
            for (JsonNode item : node) {
                addAsset(assets, item, urlField, mimeField, credential);
            }
            return assets;
        }
        addAsset(assets, node, urlField, mimeField, credential);
        return assets;
    }

    private void addAsset(List<MediaAssetDraft> assets, JsonNode item, String urlField, String mimeField, String credential) {
        if (item == null || item.isNull()) {
            return;
        }
        if (item.isTextual()) {
            assets.add(new MediaAssetDraft(maskSecret(item.asText(), credential), null, null, null, null));
            return;
        }
        String url = item.path(urlField).asText(null);
        if (url == null || url.isBlank()) {
            return;
        }
        String mime = clip(maskSecret(item.path(mimeField).asText(null), credential), MIME_TYPE_MAX);
        Integer width = item.hasNonNull("width") ? item.path("width").asInt() : null;
        Integer height = item.hasNonNull("height") ? item.path("height").asInt() : null;
        Integer durationMs = item.hasNonNull("durationMs") ? item.path("durationMs").asInt() : null;
        assets.add(new MediaAssetDraft(maskSecret(url, credential), mime, width, height, durationMs));
    }

    private String mapStatus(String providerStatus, JsonNode statusMap) {
        if (providerStatus == null || providerStatus.isBlank() || statusMap == null || !statusMap.isObject()) {
            return null;
        }
        JsonNode mapped = statusMap.get(providerStatus);
        if (mapped == null || !mapped.isTextual()) {
            mapped = statusMap.get(providerStatus.toLowerCase(Locale.ROOT));
        }
        if (mapped == null || !mapped.isTextual()) {
            return null;
        }
        String value = mapped.asText();
        return switch (value) {
            case "QUEUED", "DISPATCHING", "RUNNING", "SUCCEEDED", "FAILED", "CANCELLED" -> value;
            default -> null;
        };
    }

    private JsonNode bounded(JsonNode raw, String credential) {
        if (raw == null || raw.isMissingNode() || raw.isNull()) {
            return objectMapper.createObjectNode();
        }
        JsonNode redacted = redact(raw.deepCopy(), credential);
        if (redacted != null && redacted.isObject()) {
            return redacted;
        }
        ObjectNode wrap = objectMapper.createObjectNode();
        wrap.set("value", redacted);
        return wrap;
    }

    private JsonNode redact(JsonNode node, String credential) {
        if (node == null || node.isNull()) {
            return node;
        }
        if (node.isTextual()) {
            String original = node.asText();
            String masked = maskSecret(original, credential);
            return original.equals(masked) ? node : TextNode.valueOf(masked);
        }
        if (node instanceof ObjectNode object) {
            List<String> remove = new ArrayList<>();
            object.fields().forEachRemaining(entry -> {
                if (isSensitiveKey(entry.getKey().toLowerCase(Locale.ROOT))) {
                    remove.add(entry.getKey());
                }
            });
            remove.forEach(object::remove);
            List<Map.Entry<String, JsonNode>> replacements = new ArrayList<>();
            Iterator<Map.Entry<String, JsonNode>> fields = object.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                JsonNode redacted = redact(entry.getValue(), credential);
                if (redacted != entry.getValue()) {
                    replacements.add(Map.entry(entry.getKey(), redacted));
                }
            }
            replacements.forEach(entry -> object.set(entry.getKey(), entry.getValue()));
            return object;
        }
        if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                array.set(i, redact(array.get(i), credential));
            }
            return array;
        }
        return node;
    }

    private static boolean isSensitiveKey(String key) {
        return key.contains("key") || key.contains("secret") || key.contains("token")
                || key.contains("password") || key.contains("authorization") || key.contains("credential");
    }

    private static String safeError(String value, String credential) {
        if (value == null || value.isBlank()) {
            return value;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (containsCredential(value, credential)
                || isSensitiveKey(lower)
                || lower.contains("bearer ")
                || lower.contains("-----begin")) {
            return HIDDEN_ERROR;
        }
        return clip(maskSecret(value, credential), ERROR_MESSAGE_MAX);
    }

    private static String safeCode(String value, String credential) {
        if (value == null || value.isBlank()) {
            return value;
        }
        if (containsCredential(value, credential)) {
            return "PROVIDER_ERROR";
        }
        return clip(value, ERROR_CODE_MAX);
    }

    static String maskSecret(String value, String credential) {
        if (value == null || !usableSecret(credential)) {
            return value;
        }
        String masked = value;
        for (String variant : credentialVariants(credential)) {
            masked = masked.replace(variant, REDACTED);
        }
        return masked;
    }

    public static boolean containsCredential(String value, String credential) {
        if (value == null || !usableSecret(credential)) {
            return false;
        }
        for (String variant : credentialVariants(credential)) {
            if (value.contains(variant)) {
                return true;
            }
        }
        String trimmed = credential.trim();
        if (trimmed.length() >= 6) {
            String lowerValue = value.toLowerCase(Locale.ROOT);
            if (lowerValue.contains(trimmed.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static List<String> credentialVariants(String credential) {
        List<String> variants = new ArrayList<>(5);
        variants.add(credential);
        String trimmed = credential.trim();
        if (!trimmed.equals(credential) && !trimmed.isEmpty()) {
            variants.add(trimmed);
        }
        String encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8);
        if (!encoded.isEmpty() && !variants.contains(encoded)) {
            variants.add(encoded);
        }
        if (trimmed.length() >= 4) {
            byte[] rawBytes = trimmed.getBytes(StandardCharsets.UTF_8);
            String base64 = Base64.getEncoder().encodeToString(rawBytes);
            if (!variants.contains(base64)) {
                variants.add(base64);
            }
            String urlBase64 = Base64.getUrlEncoder().withoutPadding().encodeToString(rawBytes);
            if (!variants.contains(urlBase64)) {
                variants.add(urlBase64);
            }
        }
        return variants;
    }

    private static boolean usableSecret(String credential) {
        return credential != null && !credential.isBlank() && credential.length() >= MIN_SECRET_LENGTH;
    }

    static String clip(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }

    static String stripQuery(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        int query = url.indexOf('?');
        int hash = url.indexOf('#');
        int cut = -1;
        if (query >= 0 && hash >= 0) {
            cut = Math.min(query, hash);
        } else if (query >= 0) {
            cut = query;
        } else if (hash >= 0) {
            cut = hash;
        }
        return cut >= 0 ? url.substring(0, cut) : url;
    }

    private JsonNode readTree(String raw) {
        try {
            return objectMapper.readTree(raw == null || raw.isBlank() ? "{}" : raw);
        } catch (Exception ex) {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("unparsed", true);
            return node;
        }
    }

    private String textAt(JsonNode root, String pointer) {
        JsonNode node = at(root, pointer);
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        String text = node.isTextual() || node.isNumber() || node.isBoolean() ? node.asText() : null;
        if (text == null || text.isBlank()) {
            return null;
        }
        return text;
    }

    private JsonNode at(JsonNode root, String pointer) {
        if (root == null || pointer == null || pointer.isBlank()) {
            return MissingNode.getInstance();
        }
        String jsonPointer = pointer.startsWith("/") ? pointer : "/" + pointer.replace('.', '/');
        try {
            return root.at(jsonPointer);
        } catch (IllegalArgumentException ex) {
            return MissingNode.getInstance();
        }
    }
}
