package com.aidigital.marketplace.generation.api.dto;

import java.time.LocalDateTime;

import com.aidigital.marketplace.generation.infrastructure.entity.GenerationAssetEntity;

public record GenerationAssetView(
        Long id,
        String mediaType,
        String url,
        String mimeType,
        Integer width,
        Integer height,
        Integer durationMs,
        LocalDateTime createdAt) {

    public static GenerationAssetView from(GenerationAssetEntity entity) {
        return new GenerationAssetView(
                entity.getId(),
                entity.getMediaType(),
                entity.getUrl(),
                entity.getMimeType(),
                entity.getWidth(),
                entity.getHeight(),
                entity.getDurationMs(),
                entity.getCreatedAt());
    }
}

