package com.aidigital.marketplace.generation.api.dto;

import java.time.LocalDateTime;
import java.util.List;

import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;

public record GenerationTaskView(
        Long id,
        String taskNo,
        Long modelId,
        String modelName,
        String mediaType,
        String status,
        String prompt,
        String negativePrompt,
        Integer quotedPriceFen,
        String settlementStatus,
        String errorCode,
        String errorMessage,
        List<GenerationAssetView> assets,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime finishedAt,
        String paramsJson) {

    public GenerationTaskView(
            Long id,
            String taskNo,
            Long modelId,
            String modelName,
            String mediaType,
            String status,
            String prompt,
            String negativePrompt,
            Integer quotedPriceFen,
            String settlementStatus,
            String errorCode,
            String errorMessage,
            List<GenerationAssetView> assets,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            LocalDateTime finishedAt) {
        this(id, taskNo, modelId, modelName, mediaType, status, prompt, negativePrompt, quotedPriceFen,
                settlementStatus, errorCode, errorMessage, assets, createdAt, updatedAt, finishedAt, null);
    }

    public static GenerationTaskView from(
            GenerationTaskEntity entity, String modelName, List<GenerationAssetView> assets) {
        return new GenerationTaskView(
                entity.getId(),
                entity.getTaskNo(),
                entity.getModelId(),
                modelName,
                entity.getMediaType(),
                entity.getStatus(),
                entity.getPrompt(),
                entity.getNegativePrompt(),
                entity.getQuotedPriceFen(),
                entity.getSettlementStatus(),
                entity.getErrorCode(),
                entity.getErrorMessage(),
                assets == null ? List.of() : assets,
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getFinishedAt(),
                entity.getParamsJson());
    }
}

