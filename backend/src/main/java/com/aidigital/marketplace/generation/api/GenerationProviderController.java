package com.aidigital.marketplace.generation.api;

import java.util.List;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.aidigital.marketplace.generation.api.dto.GenerationModelProbeView;
import com.aidigital.marketplace.generation.api.dto.GenerationProviderView;
import com.aidigital.marketplace.generation.api.dto.UserGenerationProviderView;
import com.aidigital.marketplace.generation.api.dto.UserGenerationProviderWriteRequest;
import com.aidigital.marketplace.generation.application.GenerationCatalogService;
import com.aidigital.marketplace.identity.security.AuthUser;
import com.aidigital.marketplace.shared.web.DataResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/generation-providers")
public class GenerationProviderController {

    private final GenerationCatalogService catalogService;

    public GenerationProviderController(GenerationCatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping
    public DataResponse<List<GenerationProviderView>> list(@AuthenticationPrincipal AuthUser user) {
        return new DataResponse<>(catalogService.listUserProviders(user.getId()).stream()
                .map(v -> new GenerationProviderView(v.id(), "USER_" + user.getId(), v.name(), v.adapterCode(), v.status(), v.baseUrl(),
                        v.authType(), v.authHeaderName(), v.authQueryName(), null, v.credentialConfigured(), "/images/generations", "POST",
                        "/images/tasks/{providerTaskId}", "GET", null, null, "ASYNC", 60000, v.sub2Platform())).toList());
    }

    @PostMapping
    public DataResponse<GenerationProviderView> create(
            @AuthenticationPrincipal AuthUser user, @Valid @RequestBody UserGenerationProviderWriteRequest request) {
        return new DataResponse<>(toProviderView(catalogService.saveUserProvider(user.getId(), request), user.getId()));
    }

    @PutMapping("/{id}")
    public DataResponse<GenerationProviderView> update(
            @AuthenticationPrincipal AuthUser user,
            @PathVariable Long id,
            @Valid @RequestBody UserGenerationProviderWriteRequest request) {
        UserGenerationProviderView current = catalogService.getUserProvider(user.getId());
        if (current == null || !id.equals(current.id())) {
            throw new com.aidigital.marketplace.shared.web.ApiException(
                    org.springframework.http.HttpStatus.NOT_FOUND, "GENERATION_PROVIDER_NOT_FOUND", "Provider 不存在");
        }
        return new DataResponse<>(toProviderView(catalogService.saveUserProvider(user.getId(), request), user.getId()));
    }

    @PostMapping("/{id}/probe-models")
    public DataResponse<List<GenerationModelProbeView>> probeModels(
            @AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return new DataResponse<>(catalogService.probeUserModels(user.getId(), id));
    }

    @GetMapping("/me")
    public DataResponse<UserGenerationProviderView> me(@AuthenticationPrincipal AuthUser user) {
        return new DataResponse<>(catalogService.getUserProvider(user.getId()));
    }

    @PutMapping("/me")
    public DataResponse<UserGenerationProviderView> saveMe(
            @AuthenticationPrincipal AuthUser user, @Valid @RequestBody UserGenerationProviderWriteRequest request) {
        return new DataResponse<>(catalogService.saveUserProvider(user.getId(), request));
    }

    @PostMapping("/me/models/discover")
    public DataResponse<List<GenerationModelProbeView>> discover(@AuthenticationPrincipal AuthUser user) {
        UserGenerationProviderView provider = catalogService.getUserProvider(user.getId());
        if (provider == null) throw new com.aidigital.marketplace.shared.web.ApiException(
                org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROVIDER_REQUIRED", "请先保存 Provider");
        return new DataResponse<>(catalogService.probeUserModels(user.getId(), provider.id()));
    }

    private static GenerationProviderView toProviderView(UserGenerationProviderView v, Long userId) {
        return new GenerationProviderView(v.id(), "USER_" + userId, v.name(), v.adapterCode(), v.status(), v.baseUrl(), v.authType(),
                v.authHeaderName(), v.authQueryName(), null, v.credentialConfigured(), "/images/generations", "POST",
                "/images/tasks/{providerTaskId}", "GET", null, null, "ASYNC", 60000, v.sub2Platform());
    }
}

