package com.aidigital.marketplace.generation.infrastructure.adapter;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

public record MediaProviderResult(
        String mappedStatus,
        String providerTaskId,
        String providerStatus,
        String errorCode,
        String errorMessage,
        List<MediaAssetDraft> assets,
        JsonNode extras,
        int httpStatus,
        String requestUrl,
        String sanitizedRequestBody) {

    public static MediaProviderResult unmapped(int httpStatus, String requestUrl, String sanitizedRequestBody, JsonNode extras) {
        return new MediaProviderResult(
                null, null, null, "PROVIDER_RESPONSE_UNMAPPED", "上游响应缺少可映射字段", List.of(), extras, httpStatus, requestUrl, sanitizedRequestBody);
    }
}

