package com.aidigital.marketplace.generation.infrastructure.adapter;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import com.aidigital.marketplace.generation.infrastructure.entity.GenerationModelEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

public class GenericHttpRequestFactory {

    private final ObjectMapper objectMapper;
    private final GenerationHttpUrlGuard urlGuard;

    public GenericHttpRequestFactory(ObjectMapper objectMapper, GenerationHttpUrlGuard urlGuard) {
        this.objectMapper = objectMapper;
        this.urlGuard = urlGuard;
    }

    public BuiltHttpRequest submit(GenerationProviderEntity provider, GenerationModelEntity model, GenerationTaskEntity task, String credential) {
        String body = renderBody(provider.getRequestTemplateJson(), model, task);
        body = applyIdempotencyField(provider, task, body);
        return build(provider.getSubmitMethod(), provider.getBaseUrl(), provider.getSubmitPath(), provider, task, credential, body);
    }

    public BuiltHttpRequest query(GenerationProviderEntity provider, GenerationTaskEntity task, String credential) {
        if (provider.getQueryPath() == null || provider.getQueryPath().isBlank()) {
            throw new MediaProviderException("GENERATION_PROVIDER_QUERY_PATH_MISSING", "异步供应商未配置查询路径");
        }
        String method = blankTo(provider.getQueryMethod(), "GET");
        return build(method, provider.getBaseUrl(), provider.getQueryPath(), provider, task, credential, null);
    }

    public BuiltHttpRequest cancel(GenerationProviderEntity provider, GenerationTaskEntity task, String credential) {
        if (provider.getCancelPath() == null || provider.getCancelPath().isBlank()) {
            throw new MediaProviderException("GENERATION_PROVIDER_CANCEL_PATH_MISSING", "供应商未配置取消路径");
        }
        String method = blankTo(provider.getCancelMethod(), "POST");
        return build(method, provider.getBaseUrl(), provider.getCancelPath(), provider, task, credential, null);
    }

    public BuiltHttpRequest build(
            String method,
            String baseUrl,
            String path,
            GenerationProviderEntity provider,
            GenerationTaskEntity task,
            String credential,
            String body) {
        URI base = urlGuard.requireSafeHttpUrl(baseUrl);
        String resolvedPath = interpolatePath(path, task);
        if (resolvedPath.contains("://")) {
            throw new MediaProviderException("GENERATION_PROVIDER_PATH_INVALID", "请求路径不能是绝对 URL");
        }
        String url = join(base.toString(), resolvedPath);
        Map<String, String> headers = new LinkedHashMap<>();
        if (body != null) {
            headers.put("Content-Type", "application/json");
        }
        String idempotencyHeader = extraText(provider, "idempotencyHeader");
        if (idempotencyHeader != null && !idempotencyHeader.isBlank()) {
            headers.put(idempotencyHeader, task.getTaskNo());
        }
        url = applyAuth(url, headers, provider, credential);
        urlGuard.requireSafeHttpUrl(url);
        return new BuiltHttpRequest(method.toUpperCase(Locale.ROOT), url, Map.copyOf(headers), body);
    }

    public String renderBody(String templateJson, GenerationModelEntity model, GenerationTaskEntity task) {
        JsonNode params = read(task.getParamsJson());
        if (templateJson == null || templateJson.isBlank()) {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("prompt", task.getPrompt());
            if (task.getNegativePrompt() != null) {
                node.put("negativePrompt", task.getNegativePrompt());
            }
            node.put("model", model.getCode());
            node.put("mediaType", task.getMediaType());
            node.set("params", params);
            return write(node);
        }
        JsonNode template = read(templateJson);
        JsonNode rendered = replacePlaceholders(template, model, task, params);
        return write(rendered);
    }

    JsonNode replacePlaceholders(JsonNode node, GenerationModelEntity model, GenerationTaskEntity task, JsonNode params) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return node;
        }
        if (node.isTextual()) {
            String value = node.asText();
            if ("{{prompt}}".equals(value)) {
                return TextNode.valueOf(task.getPrompt() == null ? "" : task.getPrompt());
            }
            if ("{{negativePrompt}}".equals(value)) {
                return TextNode.valueOf(task.getNegativePrompt() == null ? "" : task.getNegativePrompt());
            }
            if ("{{modelCode}}".equals(value)) {
                return TextNode.valueOf(model.getCode());
            }
            if ("{{mediaType}}".equals(value)) {
                return TextNode.valueOf(task.getMediaType());
            }
            if ("{{taskNo}}".equals(value)) {
                return TextNode.valueOf(task.getTaskNo() == null ? "" : task.getTaskNo());
            }
            if ("{{params}}".equals(value) || "{{paramsJson}}".equals(value)) {
                return params;
            }
            return node;
        }
        if (node.isArray()) {
            var array = objectMapper.createArrayNode();
            for (JsonNode child : node) {
                array.add(replacePlaceholders(child, model, task, params));
            }
            return array;
        }
        if (node.isObject()) {
            ObjectNode object = objectMapper.createObjectNode();
            node.fields().forEachRemaining(entry -> object.set(entry.getKey(), replacePlaceholders(entry.getValue(), model, task, params)));
            return object;
        }
        return node;
    }

    private String applyIdempotencyField(GenerationProviderEntity provider, GenerationTaskEntity task, String body) {
        String field = extraText(provider, "idempotencyField");
        if (field == null || field.isBlank() || body == null || body.isBlank()) {
            return body;
        }
        JsonNode parsed = read(body);
        if (!parsed.isObject()) {
            return body;
        }
        ((ObjectNode) parsed).put(field, task.getTaskNo());
        return write(parsed);
    }

    private String extraText(GenerationProviderEntity provider, String name) {
        try {
            JsonNode config = read(provider.getExtraConfigJson());
            String value = config.path(name).asText(null);
            return value == null || value.isBlank() ? null : value.trim();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private String applyAuth(String url, Map<String, String> headers, GenerationProviderEntity provider, String credential) {
        String authType = provider.getAuthType() == null ? "NONE" : provider.getAuthType();
        if ("NONE".equals(authType) || credential == null || credential.isBlank()) {
            return url;
        }
        if ("BEARER".equals(authType)) {
            headers.put("Authorization", "Bearer " + credential);
            return url;
        }
        if ("HEADER".equals(authType)) {
            String name = provider.getAuthHeaderName();
            if (name == null || name.isBlank()) {
                throw new MediaProviderException("GENERATION_PROVIDER_AUTH_HEADER_MISSING", "HEADER 鉴权需要 header 名");
            }
            headers.put(name, credential);
            return url;
        }
        if ("QUERY".equals(authType)) {
            String name = provider.getAuthQueryName();
            if (name == null || name.isBlank()) {
                throw new MediaProviderException("GENERATION_PROVIDER_AUTH_QUERY_MISSING", "QUERY 鉴权需要参数名");
            }
            String joiner = url.contains("?") ? "&" : "?";
            return url + joiner + URLEncoder.encode(name, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(credential, StandardCharsets.UTF_8);
        }
        throw new MediaProviderException("GENERATION_PROVIDER_AUTH_UNSUPPORTED", "不支持的鉴权方式");
    }

    private String interpolatePath(String path, GenerationTaskEntity task) {
        String value = path == null ? "" : path.trim();
        String providerTaskId = task.getProviderTaskId() == null ? "" : task.getProviderTaskId();
        return value.replace("{{providerTaskId}}", urlEncode(providerTaskId)).replace("{providerTaskId}", urlEncode(providerTaskId));
    }

    private String join(String base, String path) {
        String prefix = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        if (path == null || path.isBlank()) {
            return prefix;
        }
        if (path.startsWith("?")) {
            return prefix + path;
        }
        return prefix + (path.startsWith("/") ? path : "/" + path);
    }

    private JsonNode read(String raw) {
        try {
            return objectMapper.readTree(raw == null || raw.isBlank() ? "{}" : raw);
        } catch (Exception ex) {
            throw new MediaProviderException("GENERATION_JSON_INVALID", "JSON 无法解析");
        }
    }

    private String write(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (Exception ex) {
            throw new MediaProviderException("GENERATION_JSON_INVALID", "JSON 无法序列化");
        }
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
