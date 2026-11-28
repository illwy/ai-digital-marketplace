package com.aidigital.marketplace.generation.api.dto;

import java.util.Map;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateGenerationTaskRequest(
        @NotNull Long modelId,
        @NotBlank @Size(max = 8000) String prompt,
        @Size(max = 4000) String negativePrompt,
        Map<String, Object> extraParams) {}

