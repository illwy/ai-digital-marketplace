package com.aidigital.marketplace.generation.api.dto;

import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public record GenerationProviderView(
        Long id,
        String code,
        String name,
        String adapterCode,
        String status,
        String baseUrl,
        String authType,
        String authHeaderName,
        String authQueryName,
        String credentialEnvName,
        boolean credentialConfigured,
        String submitPath,
        String submitMethod,
        String queryPath,
        String queryMethod,
        String cancelPath,
        String cancelMethod,
        String executionMode,
        Integer timeoutMs,
        String sub2Platform) {

    private static final ObjectMapper JSON = new ObjectMapper();

    public static GenerationProviderView from(GenerationProviderEntity entity) {
        return new GenerationProviderView(
                entity.getId(),
                entity.getCode(),
                entity.getName(),
                entity.getAdapterCode(),
                entity.getStatus(),
                entity.getBaseUrl(),
                entity.getAuthType(),
                entity.getAuthHeaderName(),
                entity.getAuthQueryName(),
                entity.getCredentialEnvName(),
                entity.getCredentialCiphertext() != null && !entity.getCredentialCiphertext().isBlank(),
                entity.getSubmitPath(),
                entity.getSubmitMethod(),
                entity.getQueryPath(),
                entity.getQueryMethod(),
                entity.getCancelPath(),
                entity.getCancelMethod(),
                entity.getExecutionMode(),
                entity.getTimeoutMs(),
                safeSub2Platform(entity));
    }

    public static String safeSub2Platform(GenerationProviderEntity entity) {
        if (entity == null
                || !"SUB2API_MEDIA".equals(entity.getAdapterCode())
                || entity.getExtraConfigJson() == null
                || entity.getExtraConfigJson().isBlank()) {
            return null;
        }
        try {
            JsonNode config = JSON.readTree(entity.getExtraConfigJson());
            String platform = config.path("platform").asText("");
            return "openai".equalsIgnoreCase(platform) || "grok".equalsIgnoreCase(platform)
                    ? platform.toLowerCase(java.util.Locale.ROOT)
                    : null;
        } catch (Exception ignored) {
            return null;
        }
    }
}
