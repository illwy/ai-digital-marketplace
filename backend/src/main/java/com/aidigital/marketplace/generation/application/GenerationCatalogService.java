package com.aidigital.marketplace.generation.application;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aidigital.marketplace.generation.api.dto.GenerationModelView;
import com.aidigital.marketplace.generation.api.dto.GenerationModelWriteRequest;
import com.aidigital.marketplace.generation.api.dto.GenerationProviderView;
import com.aidigital.marketplace.generation.api.dto.GenerationProviderWriteRequest;
import com.aidigital.marketplace.generation.api.dto.GenerationModelProbeView;
import com.aidigital.marketplace.generation.api.dto.UserGenerationModelWriteRequest;
import com.aidigital.marketplace.generation.api.dto.UserGenerationProviderView;
import com.aidigital.marketplace.generation.api.dto.UserGenerationProviderWriteRequest;
import com.aidigital.marketplace.generation.infrastructure.adapter.GenerationModelProbeClient;
import com.aidigital.marketplace.generation.infrastructure.adapter.ProviderCredentialResolver;
import com.aidigital.marketplace.generation.infrastructure.adapter.GenerationHttpUrlGuard;
import com.aidigital.marketplace.generation.infrastructure.adapter.ProviderResponseParser;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationModelEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;
import com.aidigital.marketplace.generation.infrastructure.crypto.GenerationCredentialCipher;
import com.aidigital.marketplace.generation.infrastructure.mapper.GenerationModelMapper;
import com.aidigital.marketplace.generation.infrastructure.mapper.GenerationProviderMapper;
import com.aidigital.marketplace.generation.infrastructure.mapper.GenerationTaskMapper;
import com.aidigital.marketplace.shared.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;

@Service
public class GenerationCatalogService {

    private static final Logger log = LoggerFactory.getLogger(GenerationCatalogService.class);
    private static final Pattern CREDENTIAL_ENV_NAME = Pattern.compile("GENERATION_[A-Z0-9_]+");
    private static final String RESERVED_CREDENTIAL_ENV_NAME = "GENERATION_CREDENTIAL_ENCRYPTION_KEY";
    private static final Pattern HTTP_METHOD = Pattern.compile("GET|POST|PUT|PATCH");
    private static final ObjectMapper EXTRA_CONFIG = new ObjectMapper();

    private final GenerationProviderMapper providerMapper;
    private final GenerationModelMapper modelMapper;
    private final GenerationHttpUrlGuard urlGuard;
    private final GenerationJsons jsons;
    private final GenerationCredentialCipher credentialCipher;
    private final GenerationModelProbeClient modelProbeClient;
    private final ProviderCredentialResolver credentialResolver;
    private final GenerationTaskMapper taskMapper;

    @org.springframework.beans.factory.annotation.Autowired
    public GenerationCatalogService(
            GenerationProviderMapper providerMapper,
            GenerationModelMapper modelMapper,
            GenerationHttpUrlGuard urlGuard,
            GenerationJsons jsons,
            GenerationCredentialCipher credentialCipher,
            GenerationModelProbeClient modelProbeClient,
            ProviderCredentialResolver credentialResolver,
            GenerationTaskMapper taskMapper) {
        this.providerMapper = providerMapper;
        this.modelMapper = modelMapper;
        this.urlGuard = urlGuard;
        this.jsons = jsons;
        this.credentialCipher = credentialCipher;
        this.modelProbeClient = modelProbeClient;
        this.credentialResolver = credentialResolver;
        this.taskMapper = taskMapper;
    }

    public GenerationCatalogService(
            GenerationProviderMapper providerMapper,
            GenerationModelMapper modelMapper,
            GenerationHttpUrlGuard urlGuard,
            GenerationJsons jsons,
            GenerationCredentialCipher credentialCipher,
            GenerationModelProbeClient modelProbeClient,
            ProviderCredentialResolver credentialResolver) {
        this(providerMapper, modelMapper, urlGuard, jsons, credentialCipher, modelProbeClient, credentialResolver, null);
    }

    public GenerationCatalogService(
            GenerationProviderMapper providerMapper,
            GenerationModelMapper modelMapper,
            GenerationHttpUrlGuard urlGuard,
            GenerationJsons jsons,
            GenerationCredentialCipher credentialCipher) {
        this(providerMapper, modelMapper, urlGuard, jsons, credentialCipher, null, null, null);
    }

    public List<GenerationModelView> listEnabledModels(String mediaType) {
        return listEnabledModels(null, mediaType);
    }

    public List<GenerationModelView> listEnabledModels(Long userId, String mediaType) {
        LambdaQueryWrapper<GenerationProviderEntity> providerQuery = new LambdaQueryWrapper<GenerationProviderEntity>()
                .eq(GenerationProviderEntity::getStatus, "ENABLED");
        if (userId == null) {
            providerQuery.isNull(GenerationProviderEntity::getOwnerUserId);
        } else {
            providerQuery.and(w -> w.isNull(GenerationProviderEntity::getOwnerUserId)
                    .or().eq(GenerationProviderEntity::getOwnerUserId, userId));
        }
        List<GenerationProviderEntity> providers = providerMapper.selectList(providerQuery);
        if (providers.isEmpty()) {
            return List.of();
        }
        Map<Long, GenerationProviderEntity> byId = providers.stream()
                .collect(Collectors.toMap(GenerationProviderEntity::getId, Function.identity()));
        return modelMapper.selectList(new LambdaQueryWrapper<GenerationModelEntity>()
                        .eq(GenerationModelEntity::getStatus, "ENABLED")
                        .eq(mediaType != null && !mediaType.isBlank(), GenerationModelEntity::getMediaType, mediaType)
                        .in(GenerationModelEntity::getProviderId, byId.keySet())
                        .orderByAsc(GenerationModelEntity::getId))
                .stream()
                .map(model -> {
                    GenerationProviderEntity provider = byId.get(model.getProviderId());
                    return GenerationModelView.from(
                            model,
                            provider,
                            provider.getOwnerUserId() == null ? "GLOBAL" : "USER",
                            provider.getOwnerUserId());
                })
                .toList();
    }

    public List<GenerationProviderView> listProviders() {
        return providerMapper.selectList(new LambdaQueryWrapper<GenerationProviderEntity>()
                        .isNull(GenerationProviderEntity::getOwnerUserId)
                        .orderByAsc(GenerationProviderEntity::getId))
                .stream()
                .map(GenerationProviderView::from)
                .toList();
    }

    public List<GenerationModelView> listAdminModels() {
        Map<Long, GenerationProviderEntity> providers = providerMapper.selectList(new LambdaQueryWrapper<GenerationProviderEntity>()
                        .isNull(GenerationProviderEntity::getOwnerUserId)).stream()
                .collect(Collectors.toMap(GenerationProviderEntity::getId, Function.identity()));
        return modelMapper.selectList(new LambdaQueryWrapper<GenerationModelEntity>().orderByAsc(GenerationModelEntity::getId))
                .stream()
                .map(model -> GenerationModelView.from(
                        model, providers.get(model.getProviderId()), "GLOBAL", null))
                .toList();
    }

    public GenerationModelEntity requireEnabledModel(Long id) {
        GenerationModelEntity model = modelMapper.selectById(id);
        if (model == null || !"ENABLED".equals(model.getStatus())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_MODEL_UNAVAILABLE", "模型不可用");
        }
        GenerationProviderEntity provider = requireEnabledProvider(model.getProviderId());
        Objects.requireNonNull(provider);
        return model;
    }

    public void ensureAccessible(Long userId, GenerationProviderEntity provider) {
        if (provider == null || (provider.getOwnerUserId() != null && !Objects.equals(provider.getOwnerUserId(), userId))) {
            throw new ApiException(HttpStatus.NOT_FOUND, "GENERATION_MODEL_NOT_FOUND", "模型不存在");
        }
    }

    public GenerationProviderEntity requireEnabledProvider(Long userId, Long id) {
        GenerationProviderEntity provider = requireEnabledProvider(id);
        ensureAccessible(userId, provider);
        return provider;
    }

    public GenerationProviderEntity requireEnabledProvider(Long id) {
        GenerationProviderEntity provider = providerMapper.selectById(id);
        if (provider == null || !"ENABLED".equals(provider.getStatus())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROVIDER_UNAVAILABLE", "供应商不可用");
        }
        return provider;
    }

    public GenerationModelEntity requireModel(Long id) {
        GenerationModelEntity model = modelMapper.selectById(id);
        if (model == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "GENERATION_MODEL_NOT_FOUND", "模型不存在");
        }
        return model;
    }

    @Transactional
    public GenerationProviderView createProvider(GenerationProviderWriteRequest request) {
        GenerationProviderEntity entity = new GenerationProviderEntity();
        applyProvider(entity, request);
        LocalDateTime now = LocalDateTime.now();
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        try {
            providerMapper.insert(entity);
            logCredentialWrite(entity.getId(), entity.getCode(), request.apiKey());
        } catch (DuplicateKeyException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "GENERATION_PROVIDER_CODE_EXISTS", "供应商编码已存在");
        }
        return GenerationProviderView.from(entity);
    }

    @Transactional
    public GenerationProviderView updateProvider(Long id, GenerationProviderWriteRequest request) {
        GenerationProviderEntity entity = providerMapper.selectById(id);
        if (entity == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "GENERATION_PROVIDER_NOT_FOUND", "供应商不存在");
        }
        String previewExtra = "SUB2API_MEDIA".equals(request.adapterCode())
                ? resolveSub2ApiExtraConfig(entity.getExtraConfigJson(), request.extraConfigJson())
                : optionalJson(request.extraConfigJson(), entity.getExtraConfigJson(), true);
        if (providerKeyFieldsChanged(entity, request, previewExtra) && hasActiveTasksForProvider(id)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "GENERATION_PROVIDER_IN_USE",
                    "存在进行中的生成任务，暂不允许修改供应商关键配置");
        }
        applyProvider(entity, request, true);
        entity.setUpdatedAt(LocalDateTime.now());
        try {
            providerMapper.updateById(entity);
            clearBlankProviderJson(entity.getId(), request);
            clearStoredCredential(entity, request);
            logCredentialWrite(entity.getId(), entity.getCode(), request.apiKey());
        } catch (DuplicateKeyException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "GENERATION_PROVIDER_CODE_EXISTS", "供应商编码已存在");
        }
        return GenerationProviderView.from(entity);
    }

    @Transactional
    public GenerationModelView createModel(GenerationModelWriteRequest request) {
        GenerationProviderEntity provider = requireProvider(request.providerId());
        GenerationModelEntity entity = new GenerationModelEntity();
        applyModel(entity, request);
        LocalDateTime now = LocalDateTime.now();
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        try {
            modelMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "GENERATION_MODEL_CODE_EXISTS", "模型编码已存在");
        }
        return GenerationModelView.from(entity, provider, provider.getOwnerUserId() == null ? "GLOBAL" : "USER", provider.getOwnerUserId());
    }

    @Transactional
    public GenerationModelView updateModel(Long id, GenerationModelWriteRequest request) {
        GenerationModelEntity entity = requireModel(id);
        GenerationProviderEntity provider = requireProvider(request.providerId());
        boolean keyFieldChanged = !Objects.equals(entity.getProviderId(), request.providerId())
                || !Objects.equals(entity.getCode(), request.code().trim())
                || !Objects.equals(entity.getMediaType(), request.mediaType());
        if (keyFieldChanged && hasActiveTasksForModel(id)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "GENERATION_MODEL_IN_USE",
                    "存在进行中的生成任务，暂不允许修改模型关键配置");
        }
        applyModel(entity, request, true);
        entity.setUpdatedAt(LocalDateTime.now());
        try {
            modelMapper.updateById(entity);
            clearBlankModelJson(entity.getId(), request);
        } catch (DuplicateKeyException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "GENERATION_MODEL_CODE_EXISTS", "模型编码已存在");
        }
        return GenerationModelView.from(entity, provider, provider.getOwnerUserId() == null ? "GLOBAL" : "USER", provider.getOwnerUserId());
    }

    public List<UserGenerationProviderView> listUserProviders(Long userId) {
        return providerMapper.selectList(new LambdaQueryWrapper<GenerationProviderEntity>()
                        .eq(GenerationProviderEntity::getOwnerUserId, userId)
                        .orderByDesc(GenerationProviderEntity::getId))
                .stream().map(UserGenerationProviderView::from).toList();
    }

    public UserGenerationProviderView getUserProvider(Long userId) {
        return findUserProvider(userId).map(UserGenerationProviderView::from).orElse(null);
    }

    @Transactional
    public UserGenerationProviderView saveUserProvider(Long userId, UserGenerationProviderWriteRequest request) {
        GenerationProviderEntity entity = findUserProvider(userId).orElseGet(GenerationProviderEntity::new);
        boolean creating = entity.getId() == null;
        String adapter = blankTo(request.adapterCode(), "SUB2API_MEDIA");
        String authType = blankTo(request.authType(), "BEARER");
        String platform = blankTo(request.platform(), "openai").toLowerCase(java.util.Locale.ROOT);
        String extra = "{\"platform\":\"" + platform + "\",\"modelsPath\":\"/models\"}";
        urlGuard.requireSafeHttpUrl(request.baseUrl());
        String nextStatus = "DISABLED".equals(request.status()) ? "DISABLED" : "ENABLED";
        if (!creating
                && userProviderKeyFieldsChanged(entity, request, adapter, authType, nextStatus, extra)
                && hasActiveTasksForProvider(entity.getId())) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "GENERATION_PROVIDER_IN_USE",
                    "存在进行中的生成任务，暂不允许修改供应商关键配置");
        }
        String currentCipher = entity.getCredentialCiphertext();
        String cipher = resolveCredentialCiphertext(currentCipher, request.apiKey());
        if (!"NONE".equals(authType) && cipher == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROVIDER_CREDENTIAL_REQUIRED", "请填写 API Key");
        }
        if ("HEADER".equals(authType) && blankToNull(request.authHeaderName()) == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROVIDER_AUTH_HEADER_REQUIRED", "HEADER 鉴权需要 header 名");
        }
        if ("QUERY".equals(authType) && blankToNull(request.authQueryName()) == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROVIDER_AUTH_QUERY_REQUIRED", "QUERY 鉴权需要参数名");
        }
        entity.setOwnerUserId(userId);
        entity.setCode(creating ? "USER_" + userId : entity.getCode());
        entity.setName(request.name().trim());
        entity.setAdapterCode(adapter);
        entity.setStatus(nextStatus);
        entity.setBaseUrl(request.baseUrl().trim());
        entity.setAuthType(authType);
        entity.setAuthHeaderName(blankToNull(request.authHeaderName()));
        entity.setAuthQueryName(blankToNull(request.authQueryName()));
        entity.setCredentialEnvName(null);
        entity.setCredentialCiphertext(cipher);
        entity.setSubmitPath("/images/generations");
        entity.setSubmitMethod("POST");
        entity.setQueryPath("/images/tasks/{providerTaskId}");
        entity.setQueryMethod("GET");
        entity.setCancelPath(null);
        entity.setCancelMethod(null);
        entity.setExecutionMode("ASYNC");
        entity.setRequestTemplateJson(null);
        entity.setResponseMappingJson(null);
        entity.setExtraConfigJson(extra);
        entity.setTimeoutMs(60000);
        LocalDateTime now = LocalDateTime.now();
        if (creating) entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        try {
            if (creating) {
                providerMapper.insert(entity);
            } else {
                providerMapper.updateById(entity);
                boolean clearingSecret = request.apiKey() != null && request.apiKey().isBlank();
                if (clearingSecret || entity.getAuthHeaderName() == null || entity.getAuthQueryName() == null) {
                    providerMapper.update(null, new LambdaUpdateWrapper<GenerationProviderEntity>()
                            .eq(GenerationProviderEntity::getId, entity.getId())
                            .set(clearingSecret, GenerationProviderEntity::getCredentialCiphertext, null)
                            .set(entity.getAuthHeaderName() == null, GenerationProviderEntity::getAuthHeaderName, null)
                            .set(entity.getAuthQueryName() == null, GenerationProviderEntity::getAuthQueryName, null));
                }
            }
            logCredentialWrite(entity.getId(), entity.getCode(), request.apiKey());
        } catch (DuplicateKeyException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "GENERATION_PROVIDER_EXISTS", "用户 Provider 已存在");
        }
        return UserGenerationProviderView.from(entity);
    }

    public List<GenerationModelProbeView> probeUserModels(Long userId, String providerId) {
        return probeUserModels(userId, Long.valueOf(providerId));
    }

    public List<GenerationModelProbeView> probeUserModels(Long userId, Long providerId) {
        GenerationProviderEntity provider = requireEnabledProvider(userId, providerId);
        if (modelProbeClient == null) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "GENERATION_MODEL_PROBE_UNAVAILABLE", "模型探测暂不可用");
        String credential = credentialResolver == null ? null : credentialResolver.resolve(provider);
        JsonNode data = modelProbeClient.fetchModels(provider, credential, GenerationModelProbeClient.safePath("/models"));
        List<GenerationModelProbeView> result = new java.util.ArrayList<>();
        for (JsonNode item : data.path("data")) {
            if (result.size() >= 500) {
                break;
            }
            String code = stripControlChars(item.path("id").asText("")).trim();
            if (code.isBlank() || code.length() > 64) continue;
            if (ProviderResponseParser.containsCredential(code, credential)) continue;
            String rawName = stripControlChars(item.path("name").asText(code)).trim();
            String name = rawName.isBlank() || ProviderResponseParser.containsCredential(rawName, credential)
                    ? code
                    : clipText(rawName, 128);
            String media = code.toLowerCase(java.util.Locale.ROOT).contains("video") ? "VIDEO" : "IMAGE";
            result.add(new GenerationModelProbeView(code, name, media));
        }
        return result;
    }

    public List<GenerationModelView> listUserModels(Long userId, String mediaType) {
        List<GenerationProviderEntity> providers = providerMapper.selectList(new LambdaQueryWrapper<GenerationProviderEntity>()
                .eq(GenerationProviderEntity::getOwnerUserId, userId));
        if (providers.isEmpty()) return List.of();
        Map<Long, GenerationProviderEntity> byId = providers.stream().collect(Collectors.toMap(GenerationProviderEntity::getId, Function.identity()));
        return modelMapper.selectList(new LambdaQueryWrapper<GenerationModelEntity>()
                .in(GenerationModelEntity::getProviderId, byId.keySet())
                .eq(mediaType != null && !mediaType.isBlank(), GenerationModelEntity::getMediaType, mediaType)
                .orderByAsc(GenerationModelEntity::getId)).stream()
                .map(m -> GenerationModelView.from(m, byId.get(m.getProviderId()), "USER", userId)).toList();
    }

    @Transactional
    public GenerationModelView saveUserModel(Long userId, UserGenerationModelWriteRequest request) {
        GenerationProviderEntity provider = request.providerId() == null ? findUserProvider(userId).orElseThrow(() -> new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROVIDER_REQUIRED", "请先配置 Provider")) : requireOwnedProvider(userId, request.providerId());
        String code = request.code().trim();
        GenerationModelEntity entity = modelMapper.selectOne(new LambdaQueryWrapper<GenerationModelEntity>()
                .eq(GenerationModelEntity::getProviderId, provider.getId()).eq(GenerationModelEntity::getCode, code));
        if (entity == null) {
            entity = new GenerationModelEntity();
        } else if (!Objects.equals(entity.getMediaType(), request.mediaType())
                && hasActiveTasksForModel(entity.getId())) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "GENERATION_MODEL_IN_USE",
                    "存在进行中的生成任务，暂不允许修改模型关键配置");
        }
        entity.setProviderId(provider.getId()); entity.setCode(code); entity.setName(blankTo(request.name(), code));
        entity.setMediaType(request.mediaType()); entity.setStatus("DISABLED".equals(request.status()) ? "DISABLED" : "ENABLED");
        entity.setPriceFen(0); entity.setMaxPromptLength(request.maxPromptLength() == null ? 4000 : request.maxPromptLength());
        entity.setUpdatedAt(LocalDateTime.now());
        if (entity.getId() == null) { entity.setCreatedAt(LocalDateTime.now()); modelMapper.insert(entity); } else modelMapper.updateById(entity);
        return GenerationModelView.from(entity, provider, "USER", userId);
    }

    private java.util.Optional<GenerationProviderEntity> findUserProvider(Long userId) {
        return providerMapper.selectList(new LambdaQueryWrapper<GenerationProviderEntity>()
                        .eq(GenerationProviderEntity::getOwnerUserId, userId).orderByDesc(GenerationProviderEntity::getId))
                .stream().findFirst();
    }

    private GenerationProviderEntity requireOwnedProvider(Long userId, Long id) {
        GenerationProviderEntity provider = providerMapper.selectById(id);
        if (provider == null || !Objects.equals(provider.getOwnerUserId(), userId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "GENERATION_PROVIDER_NOT_FOUND", "Provider 不存在");
        }
        return provider;
    }

    private GenerationProviderEntity requireProvider(Long id) {
        GenerationProviderEntity provider = providerMapper.selectById(id);
        if (provider == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "GENERATION_PROVIDER_NOT_FOUND", "供应商不存在");
        }
        return provider;
    }

    private void applyProvider(GenerationProviderEntity entity, GenerationProviderWriteRequest request) {
        applyProvider(entity, request, false);
    }

    private void applyProvider(GenerationProviderEntity entity, GenerationProviderWriteRequest request, boolean preserveAbsentJson) {
        urlGuard.requireSafeHttpUrl(request.baseUrl());
        jsons.requireObjectJson(request.requestTemplateJson(), "GENERATION_TEMPLATE_INVALID", "请求模板必须是 JSON 对象");
        jsons.requireObjectJson(request.responseMappingJson(), "GENERATION_MAPPING_INVALID", "响应映射必须是 JSON 对象");
        jsons.requireObjectJson(request.extraConfigJson(), "GENERATION_EXTRA_CONFIG_INVALID", "额外配置必须是 JSON");
        String extraConfigJson = "SUB2API_MEDIA".equals(request.adapterCode())
                ? resolveSub2ApiExtraConfig(entity.getExtraConfigJson(), request.extraConfigJson())
                : optionalJson(request.extraConfigJson(), entity.getExtraConfigJson(), preserveAbsentJson);
        if (request.submitPath() != null && request.submitPath().contains("://")) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROVIDER_PATH_INVALID", "请求路径不能是绝对 URL");
        }
        validateExecutionMode(request);
        validateSub2ApiMedia(request, extraConfigJson);
        String credentialCiphertext = resolveCredentialCiphertext(entity.getCredentialCiphertext(), request.apiKey());
        validateProviderAuth(request, credentialCiphertext != null);
        entity.setCode(request.code().trim());
        entity.setName(request.name().trim());
        entity.setAdapterCode(request.adapterCode());
        entity.setStatus(request.status());
        entity.setBaseUrl(request.baseUrl().trim());
        entity.setAuthType(request.authType());
        entity.setAuthHeaderName(blankToNull(request.authHeaderName()));
        entity.setAuthQueryName(blankToNull(request.authQueryName()));
        entity.setCredentialEnvName(blankToNull(request.credentialEnvName()));
        entity.setCredentialCiphertext(credentialCiphertext);
        entity.setSubmitPath(request.submitPath().trim());
        entity.setSubmitMethod(request.submitMethod());
        entity.setQueryPath(blankToNull(request.queryPath()));
        entity.setQueryMethod(blankToNull(request.queryMethod()));
        entity.setCancelPath(blankToNull(request.cancelPath()));
        entity.setCancelMethod(blankToNull(request.cancelMethod()));
        entity.setExecutionMode(request.executionMode());
        entity.setRequestTemplateJson(optionalJson(request.requestTemplateJson(), entity.getRequestTemplateJson(), preserveAbsentJson));
        entity.setResponseMappingJson(optionalJson(request.responseMappingJson(), entity.getResponseMappingJson(), preserveAbsentJson));
        entity.setExtraConfigJson(extraConfigJson);
        entity.setTimeoutMs(request.timeoutMs() == null || request.timeoutMs() <= 0 ? 30000 : request.timeoutMs());
    }

    private void applyModel(GenerationModelEntity entity, GenerationModelWriteRequest request) {
        applyModel(entity, request, false);
    }

    private void applyModel(GenerationModelEntity entity, GenerationModelWriteRequest request, boolean preserveAbsentJson) {
        jsons.requireObjectJson(request.defaultParamsJson(), "GENERATION_DEFAULT_PARAMS_INVALID", "默认参数必须是 JSON");
        jsons.requireObjectJson(request.extraConfigJson(), "GENERATION_EXTRA_CONFIG_INVALID", "额外配置必须是 JSON");
        entity.setProviderId(request.providerId());
        entity.setCode(request.code().trim());
        entity.setName(request.name().trim());
        entity.setMediaType(request.mediaType());
        entity.setStatus(request.status());
        entity.setPriceFen(request.priceFen());
        entity.setMaxPromptLength(request.maxPromptLength() == null ? 4000 : request.maxPromptLength());
        entity.setDefaultParamsJson(optionalJson(request.defaultParamsJson(), entity.getDefaultParamsJson(), preserveAbsentJson));
        entity.setExtraConfigJson(optionalJson(request.extraConfigJson(), entity.getExtraConfigJson(), preserveAbsentJson));
    }

    private void clearBlankProviderJson(Long id, GenerationProviderWriteRequest request) {
        if (!isBlank(request.requestTemplateJson())
                && !isBlank(request.responseMappingJson())
                && !isBlank(request.extraConfigJson())) {
            return;
        }
        providerMapper.update(null, new LambdaUpdateWrapper<GenerationProviderEntity>()
                .eq(GenerationProviderEntity::getId, id)
                .set(isBlank(request.requestTemplateJson()), GenerationProviderEntity::getRequestTemplateJson, null)
                .set(isBlank(request.responseMappingJson()), GenerationProviderEntity::getResponseMappingJson, null)
                .set(isBlank(request.extraConfigJson()), GenerationProviderEntity::getExtraConfigJson, null));
    }

    private void clearStoredCredential(GenerationProviderEntity entity, GenerationProviderWriteRequest request) {
        if (request.apiKey() == null || !request.apiKey().isBlank()) {
            return;
        }
        entity.setCredentialCiphertext(null);
        providerMapper.update(null, new LambdaUpdateWrapper<GenerationProviderEntity>()
                .eq(GenerationProviderEntity::getId, entity.getId())
                .set(GenerationProviderEntity::getCredentialCiphertext, null));
    }

    private String resolveCredentialCiphertext(String current, String apiKey) {
        if (apiKey == null) {
            return current;
        }
        String trimmed = apiKey.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return credentialCipher.encrypt(trimmed);
    }

    private static void logCredentialWrite(Long id, String code, String apiKey) {
        if (apiKey == null) {
            return;
        }
        log.info(
                "generation provider credential {} id={} code={}",
                apiKey.isBlank() ? "cleared" : "replaced",
                id,
                code);
    }

    private void clearBlankModelJson(Long id, GenerationModelWriteRequest request) {
        if (!isBlank(request.defaultParamsJson()) && !isBlank(request.extraConfigJson())) {
            return;
        }
        modelMapper.update(null, new LambdaUpdateWrapper<GenerationModelEntity>()
                .eq(GenerationModelEntity::getId, id)
                .set(isBlank(request.defaultParamsJson()), GenerationModelEntity::getDefaultParamsJson, null)
                .set(isBlank(request.extraConfigJson()), GenerationModelEntity::getExtraConfigJson, null));
    }

    private static String optionalJson(String incoming, String current, boolean preserveWhenAbsent) {
        if (incoming == null) {
            return preserveWhenAbsent ? current : null;
        }
        return blankToNull(incoming);
    }

    private static boolean isBlank(String value) {
        return value != null && value.isBlank();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static void validateProviderAuth(GenerationProviderWriteRequest request) {
        validateProviderAuth(request, false);
    }

    private static void validateProviderAuth(GenerationProviderWriteRequest request, boolean credentialConfigured) {
        String authType = request.authType();
        String credentialEnvName = blankToNull(request.credentialEnvName());
        if (RESERVED_CREDENTIAL_ENV_NAME.equals(credentialEnvName)) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GENERATION_PROVIDER_CREDENTIAL_ENV_INVALID",
                    "密钥环境变量名必须是 GENERATION_ 前缀");
        }
        if ("NONE".equals(authType)) {
            return;
        }
        if ("HEADER".equals(authType) && blankToNull(request.authHeaderName()) == null) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GENERATION_PROVIDER_AUTH_HEADER_REQUIRED",
                    "HEADER 鉴权需要 header 名");
        }
        if ("QUERY".equals(authType) && blankToNull(request.authQueryName()) == null) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GENERATION_PROVIDER_AUTH_QUERY_REQUIRED",
                    "QUERY 鉴权需要参数名");
        }
        if (credentialEnvName != null && !isAllowedCredentialEnvName(credentialEnvName)) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GENERATION_PROVIDER_CREDENTIAL_ENV_INVALID",
                    "密钥环境变量名必须是 GENERATION_ 前缀");
        }
        if (credentialEnvName == null && !credentialConfigured) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GENERATION_PROVIDER_CREDENTIAL_ENV_REQUIRED",
                    "该鉴权方式需要 API Key 或 GENERATION_ 密钥环境变量名");
        }
    }

    private static boolean isAllowedCredentialEnvName(String credentialEnvName) {
        return CREDENTIAL_ENV_NAME.matcher(credentialEnvName).matches()
                && !RESERVED_CREDENTIAL_ENV_NAME.equals(credentialEnvName);
    }

    private static void validateExecutionMode(GenerationProviderWriteRequest request) {
        if (!"ASYNC".equals(request.executionMode())) {
            return;
        }
        if (blankToNull(request.queryPath()) == null) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GENERATION_PROVIDER_QUERY_PATH_REQUIRED",
                    "异步供应商必须配置查询路径");
        }
        if (blankToNull(request.queryMethod()) == null) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GENERATION_PROVIDER_QUERY_METHOD_REQUIRED",
                    "异步供应商必须配置查询方法");
        }
        if (!HTTP_METHOD.matcher(request.queryMethod().trim()).matches()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GENERATION_PROVIDER_QUERY_METHOD_INVALID",
                    "异步查询方法必须是 GET、POST、PUT 或 PATCH");
        }
        if (request.queryPath().contains("://")) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROVIDER_PATH_INVALID", "请求路径不能是绝对 URL");
        }
    }

    private static void validateSub2ApiMedia(
            GenerationProviderWriteRequest request, String extraConfigJson) {
        if (!"SUB2API_MEDIA".equals(request.adapterCode())) {
            return;
        }
        if (!"BEARER".equals(request.authType())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROVIDER_AUTH_UNSUPPORTED", "SUB2API_MEDIA 只允许 Bearer 鉴权");
        }
        if (!"ASYNC".equals(request.executionMode())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_EXECUTION_MODE_UNSUPPORTED", "SUB2API_MEDIA 必须使用异步执行");
        }
        String platform = "";
        try {
            JsonNode extra = EXTRA_CONFIG.readTree(extraConfigJson == null || extraConfigJson.isBlank() ? "{}" : extraConfigJson);
            platform = extra.path("platform").asText("");
        } catch (Exception ex) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_EXTRA_CONFIG_INVALID", "额外配置必须是 JSON");
        }
        if (!"openai".equalsIgnoreCase(platform) && !"grok".equalsIgnoreCase(platform)) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GENERATION_PROTOCOL_UNSUPPORTED",
                    "SUB2API_MEDIA 需要 extraConfig.platform=openai 或 grok");
        }
    }

    private static String resolveSub2ApiExtraConfig(String storedJson, String incomingJson) {
        if (incomingJson == null) {
            return storedJson;
        }
        if (incomingJson.isBlank()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GENERATION_PROTOCOL_UNSUPPORTED",
                    "SUB2API_MEDIA 必须保留平台配置；如需移除请先切换为通用 HTTP 适配器");
        }
        try {
            JsonNode incomingNode = EXTRA_CONFIG.readTree(incomingJson);
            if (incomingNode == null || !incomingNode.isObject()) {
                throw new IllegalArgumentException("extraConfig must be an object");
            }
            ObjectNode merged = EXTRA_CONFIG.createObjectNode();
            if (storedJson != null && !storedJson.isBlank()) {
                JsonNode storedNode = EXTRA_CONFIG.readTree(storedJson);
                if (storedNode != null && storedNode.isObject()) {
                    merged.setAll((ObjectNode) storedNode);
                }
            }
            merged.setAll((ObjectNode) incomingNode);
            return EXTRA_CONFIG.writeValueAsString(merged);
        } catch (Exception ex) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GENERATION_EXTRA_CONFIG_INVALID",
                    "额外配置必须是 JSON 对象");
        }
    }

    private boolean hasActiveTasksForProvider(Long providerId) {
        if (taskMapper == null || providerId == null) {
            return false;
        }
        Long count = taskMapper.selectCount(new LambdaQueryWrapper<GenerationTaskEntity>()
                .eq(GenerationTaskEntity::getProviderId, providerId)
                .in(GenerationTaskEntity::getStatus, List.of("QUEUED", "DISPATCHING", "RUNNING")));
        return count != null && count > 0;
    }

    private boolean hasActiveTasksForModel(Long modelId) {
        if (taskMapper == null || modelId == null) {
            return false;
        }
        Long count = taskMapper.selectCount(new LambdaQueryWrapper<GenerationTaskEntity>()
                .eq(GenerationTaskEntity::getModelId, modelId)
                .in(GenerationTaskEntity::getStatus, List.of("QUEUED", "DISPATCHING", "RUNNING")));
        return count != null && count > 0;
    }

    private static boolean providerKeyFieldsChanged(
            GenerationProviderEntity current,
            GenerationProviderWriteRequest request,
            String nextExtraConfigJson) {
        String nextTemplate = optionalJson(request.requestTemplateJson(), current.getRequestTemplateJson(), true);
        String nextMapping = optionalJson(request.responseMappingJson(), current.getResponseMappingJson(), true);
        return !Objects.equals(current.getAdapterCode(), request.adapterCode())
                || !Objects.equals(current.getBaseUrl(), request.baseUrl().trim())
                || !Objects.equals(current.getAuthType(), request.authType())
                || !Objects.equals(current.getAuthHeaderName(), blankToNull(request.authHeaderName()))
                || !Objects.equals(current.getAuthQueryName(), blankToNull(request.authQueryName()))
                || !Objects.equals(current.getCredentialEnvName(), blankToNull(request.credentialEnvName()))
                || !Objects.equals(current.getSubmitPath(), request.submitPath().trim())
                || !Objects.equals(current.getSubmitMethod(), request.submitMethod())
                || !Objects.equals(current.getQueryPath(), blankToNull(request.queryPath()))
                || !Objects.equals(current.getQueryMethod(), blankToNull(request.queryMethod()))
                || !Objects.equals(current.getCancelPath(), blankToNull(request.cancelPath()))
                || !Objects.equals(current.getCancelMethod(), blankToNull(request.cancelMethod()))
                || !Objects.equals(current.getExecutionMode(), request.executionMode())
                || !Objects.equals(current.getRequestTemplateJson(), nextTemplate)
                || !Objects.equals(current.getResponseMappingJson(), nextMapping)
                || !Objects.equals(current.getExtraConfigJson(), nextExtraConfigJson)
                || ("ENABLED".equals(current.getStatus()) && "DISABLED".equals(request.status()))
                || request.apiKey() != null;
    }

    private static boolean userProviderKeyFieldsChanged(
            GenerationProviderEntity current,
            UserGenerationProviderWriteRequest request,
            String adapter,
            String authType,
            String nextStatus,
            String nextExtraConfigJson) {
        return !Objects.equals(current.getAdapterCode(), adapter)
                || !Objects.equals(current.getBaseUrl(), request.baseUrl().trim())
                || !Objects.equals(current.getAuthType(), authType)
                || !Objects.equals(current.getAuthHeaderName(), blankToNull(request.authHeaderName()))
                || !Objects.equals(current.getAuthQueryName(), blankToNull(request.authQueryName()))
                || !Objects.equals(current.getExtraConfigJson(), nextExtraConfigJson)
                || ("ENABLED".equals(current.getStatus()) && "DISABLED".equals(nextStatus))
                || request.apiKey() != null;
    }

    private static String stripControlChars(String value) {
        return value == null ? "" : value.replaceAll("\\p{Cntrl}", "");
    }

    private static String clipText(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }
}
