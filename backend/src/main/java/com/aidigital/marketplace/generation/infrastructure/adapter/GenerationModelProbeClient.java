package com.aidigital.marketplace.generation.infrastructure.adapter;

import java.net.URI;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;
import com.aidigital.marketplace.generation.infrastructure.adapter.GenerationHttpUrlGuard;
import com.aidigital.marketplace.shared.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@Component
public class GenerationModelProbeClient {

    private static final int MAX_BODY_CHARS = 1_000_000;

    private final PinnedGenerationHttpClient httpClient;
    private final GenericHttpRequestFactory requestFactory;
    private final ObjectMapper objectMapper;

    @org.springframework.beans.factory.annotation.Autowired
    public GenerationModelProbeClient(
            ObjectMapper objectMapper, GenerationHttpUrlGuard urlGuard) {
        this(new PinnedGenerationHttpClient(urlGuard),
                new GenericHttpRequestFactory(objectMapper, urlGuard), objectMapper);
    }

    public GenerationModelProbeClient(
            PinnedGenerationHttpClient httpClient, GenericHttpRequestFactory requestFactory, ObjectMapper objectMapper) {
        this.httpClient = httpClient;
        this.requestFactory = requestFactory;
        this.objectMapper = objectMapper;
    }

    public JsonNode fetchModels(GenerationProviderEntity provider, String credential, String modelsPath) {
        BuiltHttpRequest built = requestFactory.build(
                "GET", provider.getBaseUrl(), modelsPath, provider, probeTask(), credential, null);
        int timeoutMs = provider.getTimeoutMs() == null || provider.getTimeoutMs() <= 0 ? 30000 : provider.getTimeoutMs();
        try {
            try (PinnedGenerationHttpClient.PinnedHttpResponse response = httpClient.exchange(
                    "GET", URI.create(built.url()), built.headers(), null, timeoutMs)) {
            if (response.firstHeader("Content-Length").map(value -> {
                try {
                    return Long.parseLong(value.trim()) > MAX_BODY_CHARS;
                } catch (NumberFormatException ex) {
                    return false;
                }
            }).orElse(false)) {
                throw probeFailed();
            }
            String body;
            try (InputStream input = response.body(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int total = 0;
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    total += read;
                    if (total > MAX_BODY_CHARS) throw probeFailed();
                    output.write(buffer, 0, read);
                }
                body = output.toString(java.nio.charset.StandardCharsets.UTF_8);
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw probeFailed();
            }
            JsonNode parsed = objectMapper.readTree(body.isBlank() ? "{}" : body);
            if (parsed == null || !parsed.isObject() || !parsed.path("data").isArray()) {
                throw probeFailed();
            }
            return parsed;
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw probeFailed();
        }
    }

    private static GenerationTaskEntityStub probeTask() {
        return new GenerationTaskEntityStub();
    }

    private static ApiException probeFailed() {
        return new ApiException(HttpStatus.BAD_GATEWAY, "GENERATION_MODEL_PROBE_FAILED", "模型探测失败");
    }

    /** Task placeholder so path interpolation has nothing to leak. */
    private static final class GenerationTaskEntityStub extends com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity {
        private GenerationTaskEntityStub() {
            setTaskNo("");
            setProviderTaskId("");
        }
    }

    public static String safePath(String raw) {
        String path = raw == null || raw.isBlank() ? "/models" : raw.trim();
        if (!path.startsWith("/") || path.startsWith("//") || path.contains("://") || path.contains("\\")
                || path.contains("?") || path.contains("#") || path.contains("..")
                || path.toLowerCase(Locale.ROOT).contains("%2e")) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROVIDER_PATH_INVALID", "模型探测路径无效");
        }
        return path;
    }
}

