package com.aidigital.marketplace.generation.api.dto;

import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;

public record UserGenerationProviderView(
        Long id,
        String name,
        String adapterCode,
        String sub2Platform,
        String baseUrl,
        String authType,
        String authHeaderName,
        String authQueryName,
        boolean credentialConfigured,
        String status,
        String updatedAt) {

    public static UserGenerationProviderView from(GenerationProviderEntity entity) {
        String platform = null;
        String config = entity.getExtraConfigJson();
        if (config != null && !config.isBlank()) {
            try {
                com.fasterxml.jackson.databind.JsonNode node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(config);
                String value = node.path("platform").asText(null);
                if ("openai".equalsIgnoreCase(value) || "grok".equalsIgnoreCase(value)) {
                    platform = value.toLowerCase(java.util.Locale.ROOT);
                }
            } catch (Exception ignored) {
                // The provider write path validates this JSON. Do not fail a masked view on a legacy row.
            }
        }
        return new UserGenerationProviderView(entity.getId(), entity.getName(), entity.getAdapterCode(), platform,
                entity.getBaseUrl(), entity.getAuthType(), entity.getAuthHeaderName(), entity.getAuthQueryName(),
                entity.getCredentialCiphertext() != null && !entity.getCredentialCiphertext().isBlank(),
                entity.getStatus(), entity.getUpdatedAt() == null ? null : entity.getUpdatedAt().toString());
    }
}
