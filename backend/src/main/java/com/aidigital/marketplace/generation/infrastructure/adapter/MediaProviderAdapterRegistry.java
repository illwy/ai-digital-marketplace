package com.aidigital.marketplace.generation.infrastructure.adapter;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.shared.web.ApiException;

@Component
public class MediaProviderAdapterRegistry {

    private final List<MediaProviderAdapter> adapters;

    public MediaProviderAdapterRegistry(List<MediaProviderAdapter> adapters) {
        this.adapters = adapters;
    }

    public MediaProviderAdapter require(GenerationProviderEntity provider) {
        String code = provider.getAdapterCode();
        return adapters.stream()
                .filter(adapter -> adapter.supports(code))
                .findFirst()
                .orElseThrow(() -> new ApiException(
                        HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_ADAPTER_UNSUPPORTED", "不支持的供应商适配器"));
    }
}

