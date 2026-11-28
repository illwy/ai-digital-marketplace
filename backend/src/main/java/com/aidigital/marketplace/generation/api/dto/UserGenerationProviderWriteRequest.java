package com.aidigital.marketplace.generation.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UserGenerationProviderWriteRequest(
        @NotBlank @Size(max = 128) String name,
        @NotBlank @Size(max = 512) String baseUrl,
        @Size(max = 2048) String apiKey,
        @Pattern(regexp = "BEARER|HEADER|QUERY|NONE") String authType,
        @Size(max = 64) String authHeaderName,
        @Size(max = 64) String authQueryName,
        @Pattern(regexp = "GENERIC_HTTP|SUB2API_MEDIA") String adapterCode,
        @Pattern(regexp = "openai|grok") String platform,
        @Pattern(regexp = "ENABLED|DISABLED") String status) {}

