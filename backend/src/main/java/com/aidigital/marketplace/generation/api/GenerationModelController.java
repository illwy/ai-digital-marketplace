package com.aidigital.marketplace.generation.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.aidigital.marketplace.generation.api.dto.GenerationModelView;
import com.aidigital.marketplace.generation.api.dto.UserGenerationModelWriteRequest;
import com.aidigital.marketplace.identity.security.AuthUser;
import com.aidigital.marketplace.generation.application.GenerationCatalogService;
import com.aidigital.marketplace.shared.web.DataResponse;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/generation-models")
public class GenerationModelController {

    private final GenerationCatalogService catalogService;

    public GenerationModelController(GenerationCatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping
    public DataResponse<List<GenerationModelView>> list(@AuthenticationPrincipal AuthUser user, @RequestParam(required = false) String mediaType) {
        return new DataResponse<>(catalogService.listEnabledModels(user.getId(), mediaType));
    }

    @GetMapping("/me")
    public DataResponse<List<GenerationModelView>> mine(@AuthenticationPrincipal AuthUser user, @RequestParam(required = false) String mediaType) {
        return new DataResponse<>(catalogService.listUserModels(user.getId(), mediaType));
    }

    @PostMapping("/me")
    public DataResponse<GenerationModelView> saveMine(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody UserGenerationModelWriteRequest request) {
        return new DataResponse<>(catalogService.saveUserModel(user.getId(), request));
    }
}
