package com.aidigital.marketplace.generation.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record GenerationProviderWriteRequest(
        @NotBlank @Size(max = 64) String code,
        @NotBlank @Size(max = 128) String name,
        @NotBlank @Pattern(regexp = "GENERIC_HTTP|SUB2API_MEDIA") String adapterCode,
        @NotBlank @Pattern(regexp = "ENABLED|DISABLED") String status,
        @NotBlank @Size(max = 512) String baseUrl,
        @NotBlank @Pattern(regexp = "NONE|BEARER|HEADER|QUERY") String authType,
        @Size(max = 64) String authHeaderName,
        @Size(max = 64) String authQueryName,
        @Size(max = 128) @Pattern(regexp = "|GENERATION_[A-Z0-9_]+") String credentialEnvName,
        @NotBlank @Size(max = 256) String submitPath,
        @NotBlank @Pattern(regexp = "GET|POST|PUT|PATCH") String submitMethod,
        @Size(max = 256) String queryPath,
        @Pattern(regexp = "|GET|POST|PUT|PATCH") String queryMethod,
        @Size(max = 256) String cancelPath,
        @Pattern(regexp = "|GET|POST|PUT|PATCH|DELETE") String cancelMethod,
        @NotBlank @Pattern(regexp = "SYNC|ASYNC") String executionMode,
        String requestTemplateJson,
        String responseMappingJson,
        String extraConfigJson,
        Integer timeoutMs,
        @Size(max = 2048) String apiKey) {}
