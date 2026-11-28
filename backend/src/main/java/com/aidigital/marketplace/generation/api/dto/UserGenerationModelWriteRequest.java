package com.aidigital.marketplace.generation.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UserGenerationModelWriteRequest(
        Long providerId,
        @NotBlank @Size(max = 64) String code,
        @Size(max = 128) String name,
        @NotBlank @Pattern(regexp = "IMAGE|VIDEO") String mediaType,
        @Pattern(regexp = "ENABLED|DISABLED") String status,
        @Min(1) Integer maxPromptLength) {}

