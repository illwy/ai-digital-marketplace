package com.aidigital.marketplace.generation.api.dto;

import com.aidigital.marketplace.generation.infrastructure.entity.GenerationModelEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;

public record GenerationModelView(
        Long id,
        Long providerId,
        String providerName,
        String code,
        String name,
        String mediaType,
        String status,
        Integer priceFen,
        Integer maxPromptLength,
        String scope,
        Long ownerUserId,
        String adapterCode,
        String sub2Platform) {

    public GenerationModelView(
            Long id,
            Long providerId,
            String providerName,
            String code,
            String name,
            String mediaType,
            String status,
            Integer priceFen,
            Integer maxPromptLength,
            String scope,
            Long ownerUserId) {
        this(id, providerId, providerName, code, name, mediaType, status, priceFen, maxPromptLength,
                scope, ownerUserId, null, null);
    }

    public static GenerationModelView from(GenerationModelEntity entity, String providerName) {
        return new GenerationModelView(
                entity.getId(),
                entity.getProviderId(),
                providerName,
                entity.getCode(),
                entity.getName(),
                entity.getMediaType(),
                entity.getStatus(),
                entity.getPriceFen(),
                entity.getMaxPromptLength(),
                "GLOBAL",
                null,
                null,
                null);
    }

    public static GenerationModelView from(GenerationModelEntity entity, String providerName, String scope, Long ownerUserId) {
        return new GenerationModelView(
                entity.getId(),
                entity.getProviderId(),
                providerName,
                entity.getCode(),
                entity.getName(),
                entity.getMediaType(),
                entity.getStatus(),
                entity.getPriceFen(),
                entity.getMaxPromptLength(),
                scope,
                ownerUserId,
                null,
                null);
    }

    public static GenerationModelView from(
            GenerationModelEntity entity, GenerationProviderEntity provider, String scope, Long ownerUserId) {
        return new GenerationModelView(
                entity.getId(),
                entity.getProviderId(),
                provider == null ? null : provider.getName(),
                entity.getCode(),
                entity.getName(),
                entity.getMediaType(),
                entity.getStatus(),
                entity.getPriceFen(),
                entity.getMaxPromptLength(),
                scope,
                ownerUserId,
                provider == null ? null : provider.getAdapterCode(),
                GenerationProviderView.safeSub2Platform(provider));
    }

}
