package com.aidigital.marketplace.generation.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.aidigital.marketplace.generation.api.dto.GenerationModelView;
import com.aidigital.marketplace.generation.api.dto.GenerationModelWriteRequest;
import com.aidigital.marketplace.generation.application.GenerationCatalogService;
import com.aidigital.marketplace.shared.web.DataResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/admin/generation-models")
public class AdminGenerationModelController {

    private final GenerationCatalogService catalogService;

    public AdminGenerationModelController(GenerationCatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping
    public DataResponse<List<GenerationModelView>> list() {
        return new DataResponse<>(catalogService.listAdminModels());
    }

    @PostMapping
    public DataResponse<GenerationModelView> create(@Valid @RequestBody GenerationModelWriteRequest request) {
        return new DataResponse<>(catalogService.createModel(request));
    }

    @PutMapping("/{id}")
    public DataResponse<GenerationModelView> update(
            @PathVariable Long id, @Valid @RequestBody GenerationModelWriteRequest request) {
        return new DataResponse<>(catalogService.updateModel(id, request));
    }
}

