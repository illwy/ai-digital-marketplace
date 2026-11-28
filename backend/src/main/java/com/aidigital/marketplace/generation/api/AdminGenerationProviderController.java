package com.aidigital.marketplace.generation.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.aidigital.marketplace.generation.api.dto.GenerationProviderView;
import com.aidigital.marketplace.generation.api.dto.GenerationProviderWriteRequest;
import com.aidigital.marketplace.generation.application.GenerationCatalogService;
import com.aidigital.marketplace.shared.web.DataResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/admin/generation-providers")
public class AdminGenerationProviderController {

    private final GenerationCatalogService catalogService;

    public AdminGenerationProviderController(GenerationCatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping
    public DataResponse<List<GenerationProviderView>> list() {
        return new DataResponse<>(catalogService.listProviders());
    }

    @PostMapping
    public DataResponse<GenerationProviderView> create(@Valid @RequestBody GenerationProviderWriteRequest request) {
        return new DataResponse<>(catalogService.createProvider(request));
    }

    @PutMapping("/{id}")
    public DataResponse<GenerationProviderView> update(
            @PathVariable Long id, @Valid @RequestBody GenerationProviderWriteRequest request) {
        return new DataResponse<>(catalogService.updateProvider(id, request));
    }
}

