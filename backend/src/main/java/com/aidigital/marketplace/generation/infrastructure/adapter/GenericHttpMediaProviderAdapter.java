package com.aidigital.marketplace.generation.infrastructure.adapter;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;

import com.aidigital.marketplace.generation.config.GenerationProperties;
import com.fasterxml.jackson.databind.ObjectMapper;

@Component
public class GenericHttpMediaProviderAdapter implements MediaProviderAdapter {

    public static final String ADAPTER_CODE = "GENERIC_HTTP";

    private final ObjectMapper objectMapper;
    private final GenerationProperties properties;
    private final GenericHttpRequestFactory requestFactory;
    private final ProviderResponseParser responseParser;
    private final PinnedGenerationHttpClient httpClient;

    @Autowired
    public GenericHttpMediaProviderAdapter(
            ObjectMapper objectMapper, GenerationProperties properties, GenerationHttpUrlGuard urlGuard) {
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.requestFactory = new GenericHttpRequestFactory(objectMapper, urlGuard);
        this.responseParser = new ProviderResponseParser(objectMapper);
        this.httpClient = new PinnedGenerationHttpClient(urlGuard);
    }

    GenericHttpMediaProviderAdapter(
            ObjectMapper objectMapper,
            GenerationProperties properties,
            GenericHttpRequestFactory requestFactory,
            ProviderResponseParser responseParser,
            PinnedGenerationHttpClient httpClient) {
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.requestFactory = requestFactory;
        this.responseParser = responseParser;
        this.httpClient = httpClient;
    }

    @Override
    public boolean supports(String adapterCode) {
        return ADAPTER_CODE.equals(adapterCode) || adapterCode == null || adapterCode.isBlank();
    }

    @Override
    public BuiltHttpRequest buildSubmitRequest(MediaSubmitCommand command) {
        return requestFactory.submit(command.provider(), command.model(), command.task(), command.credential());
    }

    @Override
    public BuiltHttpRequest buildQueryRequest(MediaQueryCommand command) {
        return requestFactory.query(command.provider(), command.task(), command.credential());
    }

    @Override
    public BuiltHttpRequest buildCancelRequest(MediaCancelCommand command) {
        return requestFactory.cancel(command.provider(), command.task(), command.credential());
    }

    @Override
    public MediaProviderResult parseResponse(String mappingJson, int httpStatus, String rawBody) {
        return responseParser.parse(mappingJson, httpStatus, rawBody, "", "{}");
    }

    @Override
    public MediaProviderResult submit(MediaSubmitCommand command) {
        BuiltHttpRequest request = buildSubmitRequest(command);
        return execute(command.provider().getResponseMappingJson(), request, timeoutMs(command.provider()), command.credential());
    }

    @Override
    public MediaProviderResult query(MediaQueryCommand command) {
        BuiltHttpRequest request = buildQueryRequest(command);
        return execute(command.provider().getResponseMappingJson(), request, timeoutMs(command.provider()), command.credential());
    }

    @Override
    public MediaProviderResult cancel(MediaCancelCommand command) {
        BuiltHttpRequest request = buildCancelRequest(command);
        return execute(command.provider().getResponseMappingJson(), request, timeoutMs(command.provider()), command.credential());
    }

    public GenericHttpRequestFactory requestFactory() {
        return requestFactory;
    }

    public ProviderResponseParser responseParser() {
        return responseParser;
    }

    private MediaProviderResult execute(String mappingJson, BuiltHttpRequest built, int timeoutMs, String credential) {
        try {
            String method = built.method().toUpperCase(Locale.ROOT);
            String body = "GET".equals(method) || "DELETE".equals(method) ? null : built.body();
            int maxBytes = Math.max(1024, properties.getMaxRawJsonChars());
            try (PinnedGenerationHttpClient.PinnedHttpResponse response = httpClient.exchange(
                    method, URI.create(built.url()), built.headers(), body, timeoutMs)) {
                if (declaredLengthExceeds(response, maxBytes)) {
                    return tooLargeResult(response.statusCode(), built.url());
                }
                byte[] payload;
                try (InputStream input = response.body()) {
                    payload = readBounded(input, maxBytes);
                }
                if (payload == null) {
                    return tooLargeResult(response.statusCode(), built.url());
                }
                String raw = new String(payload, StandardCharsets.UTF_8);
                return responseParser.parse(mappingJson, response.statusCode(), raw, built.url(), "{}", credential);
            }
        } catch (MediaProviderException ex) {
            throw sanitized(ex);
        } catch (Exception ex) {
            throw new MediaProviderException("GENERATION_PROVIDER_REQUEST_FAILED", "上游请求失败");
        }
    }

    private MediaProviderResult tooLargeResult(int httpStatus, String url) {
        String mappedStatus = httpStatus >= 200 && httpStatus < 300 ? null : "FAILED";
        return new MediaProviderResult(
                mappedStatus,
                null,
                null,
                "GENERATION_RESPONSE_TOO_LARGE",
                "上游响应超过可读取的大小",
                List.of(),
                objectMapper.createObjectNode(),
                httpStatus,
                ProviderResponseParser.stripQuery(url),
                "{}");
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

    private static byte[] readBounded(InputStream in, int limit) throws java.io.IOException {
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

    private static MediaProviderException sanitized(MediaProviderException ex) {
        if (ex.getCause() == null) {
            return ex;
        }
        return new MediaProviderException(ex.getCode(), ex.getMessage());
    }

    private int timeoutMs(com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity provider) {
        int leaseBound = Math.max(1_000, properties.getLeaseTimeoutSeconds() * 1_000 - 5_000);
        if (provider.getTimeoutMs() != null && provider.getTimeoutMs() > 0) {
            return Math.min(provider.getTimeoutMs(), Math.min(120_000, leaseBound));
        }
        return Math.min(properties.getHttpTimeoutMs(), leaseBound);
    }

    private String clip(String raw) {
        if (raw == null) {
            return "{}";
        }
        int max = Math.max(1024, properties.getMaxRawJsonChars());
        if (raw.length() <= max) {
            return raw;
        }
        return raw.substring(0, max);
    }

    ObjectMapper objectMapper() {
        return objectMapper;
    }
}
