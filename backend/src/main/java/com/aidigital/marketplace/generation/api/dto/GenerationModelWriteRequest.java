package com.aidigital.marketplace.generation.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record GenerationModelWriteRequest(
        @NotNull Long providerId,
        @NotBlank @Size(max = 64) String code,
        @NotBlank @Size(max = 128) String name,
        @NotBlank @Pattern(regexp = "IMAGE|VIDEO") String mediaType,
        @NotBlank @Pattern(regexp = "ENABLED|DISABLED") String status,
        @NotNull @Min(0) Integer priceFen,
        @Min(1) Integer maxPromptLength,
        String defaultParamsJson,
        String extraConfigJson) {}

