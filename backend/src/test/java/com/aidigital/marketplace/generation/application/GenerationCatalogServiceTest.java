package com.aidigital.marketplace.generation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.aidigital.marketplace.generation.api.dto.GenerationModelProbeView;
import com.aidigital.marketplace.generation.api.dto.GenerationModelWriteRequest;
import com.aidigital.marketplace.generation.api.dto.GenerationProviderView;
import com.aidigital.marketplace.generation.api.dto.GenerationProviderWriteRequest;
import com.aidigital.marketplace.generation.api.dto.UserGenerationProviderWriteRequest;
import com.aidigital.marketplace.generation.infrastructure.adapter.GenerationHttpUrlGuard;
import com.aidigital.marketplace.generation.infrastructure.adapter.GenerationModelProbeClient;
import com.aidigital.marketplace.generation.infrastructure.adapter.ProviderCredentialResolver;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationModelEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;
import com.aidigital.marketplace.generation.infrastructure.crypto.GenerationCredentialCipher;
import com.aidigital.marketplace.generation.infrastructure.mapper.GenerationModelMapper;
import com.aidigital.marketplace.generation.infrastructure.mapper.GenerationProviderMapper;
import com.aidigital.marketplace.generation.infrastructure.mapper.GenerationTaskMapper;
import com.aidigital.marketplace.shared.web.ApiException;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class GenerationCatalogServiceTest {

    @Mock
    private GenerationProviderMapper providerMapper;
    @Mock
    private GenerationModelMapper modelMapper;
    @Mock
    private GenerationHttpUrlGuard urlGuard;
    @Mock
    private GenerationModelProbeClient modelProbeClient;
    @Mock
    private ProviderCredentialResolver credentialResolver;
    @Mock
    private GenerationTaskMapper taskMapper;

    private GenerationCatalogService catalogService;
    private GenerationCredentialCipher credentialCipher;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, GenerationProviderEntity.class);
        TableInfoHelper.initTableInfo(assistant, GenerationModelEntity.class);
        TableInfoHelper.initTableInfo(assistant, GenerationTaskEntity.class);
    }

    @BeforeEach
    void setUp() {
        credentialCipher = new GenerationCredentialCipher("test-generation-credential-encryption-key-32");
        catalogService = new GenerationCatalogService(
                providerMapper,
                modelMapper,
                urlGuard,
                new GenerationJsons(new ObjectMapper()),
                credentialCipher,
                modelProbeClient,
                credentialResolver,
                taskMapper);
    }

    @Test
    void createStoresNullWhenOptionalJsonIsAbsent() {
        when(providerMapper.insert(any(GenerationProviderEntity.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, GenerationProviderEntity.class).setId(7L);
            return 1;
        });

        catalogService.createProvider(providerRequest(null, null, null, "ENABLED"));

        ArgumentCaptor<GenerationProviderEntity> captor = ArgumentCaptor.forClass(GenerationProviderEntity.class);
        verify(providerMapper).insert(captor.capture());
        assertThat(captor.getValue().getRequestTemplateJson()).isNull();
        assertThat(captor.getValue().getResponseMappingJson()).isNull();
        assertThat(captor.getValue().getExtraConfigJson()).isNull();
        verify(providerMapper, never()).update(isNull(), any());
    }

    @Test
    void updateKeepsStoredJsonWhenOptionalFieldsAreNull() {
        when(providerMapper.selectById(7L)).thenReturn(storedProvider());

        catalogService.updateProvider(7L, providerRequest(null, null, null, "DISABLED"));

        ArgumentCaptor<GenerationProviderEntity> captor = ArgumentCaptor.forClass(GenerationProviderEntity.class);
        verify(providerMapper).updateById(captor.capture());
        GenerationProviderEntity updated = captor.getValue();
        assertThat(updated.getStatus()).isEqualTo("DISABLED");
        assertThat(updated.getName()).isEqualTo("renamed");
        assertThat(updated.getRequestTemplateJson()).isEqualTo("{\"prompt\":\"{{prompt}}\"}");
        assertThat(updated.getResponseMappingJson()).isEqualTo("{\"status\":\"/status\"}");
        assertThat(updated.getExtraConfigJson()).isEqualTo("{\"idempotencyHeader\":\"Idempotency-Key\"}");
        verify(providerMapper, never()).update(isNull(), any());
    }

    @Test
    void updateClearsJsonWhenBlankStringIsExplicit() {
        when(providerMapper.selectById(7L)).thenReturn(storedProvider());

        catalogService.updateProvider(7L, providerRequest("  ", "", " {\"keep\":true} ", "ENABLED"));

        ArgumentCaptor<GenerationProviderEntity> captor = ArgumentCaptor.forClass(GenerationProviderEntity.class);
        verify(providerMapper).updateById(captor.capture());
        assertThat(captor.getValue().getRequestTemplateJson()).isNull();
        assertThat(captor.getValue().getResponseMappingJson()).isNull();
        assertThat(captor.getValue().getExtraConfigJson()).isEqualTo("{\"keep\":true}");
        verify(providerMapper).update(isNull(), any(Wrapper.class));
    }

    @Test
    void updateModelKeepsStoredJsonWhenOptionalFieldsAreNull() {
        when(modelMapper.selectById(9L)).thenReturn(storedModel());
        when(providerMapper.selectById(3L)).thenReturn(storedProvider());

        catalogService.updateModel(9L, modelRequest(null, null, "DISABLED", 250));

        ArgumentCaptor<GenerationModelEntity> captor = ArgumentCaptor.forClass(GenerationModelEntity.class);
        verify(modelMapper).updateById(captor.capture());
        GenerationModelEntity updated = captor.getValue();
        assertThat(updated.getStatus()).isEqualTo("DISABLED");
        assertThat(updated.getPriceFen()).isEqualTo(250);
        assertThat(updated.getDefaultParamsJson()).isEqualTo("{\"size\":\"1024\"}");
        assertThat(updated.getExtraConfigJson()).isEqualTo("{\"mode\":\"fast\"}");
        verify(modelMapper, never()).update(isNull(), any());
    }

    private static GenerationProviderEntity storedProvider() {
        GenerationProviderEntity entity = new GenerationProviderEntity();
        entity.setId(7L);
        entity.setRequestTemplateJson("{\"prompt\":\"{{prompt}}\"}");
        entity.setResponseMappingJson("{\"status\":\"/status\"}");
        entity.setExtraConfigJson("{\"idempotencyHeader\":\"Idempotency-Key\"}");
        return entity;
    }

    private static GenerationModelEntity storedModel() {
        GenerationModelEntity entity = new GenerationModelEntity();
        entity.setId(9L);
        entity.setDefaultParamsJson("{\"size\":\"1024\"}");
        entity.setExtraConfigJson("{\"mode\":\"fast\"}");
        return entity;
    }

    private static GenerationProviderWriteRequest providerRequest(
            String requestTemplateJson, String responseMappingJson, String extraConfigJson, String status) {
        return new GenerationProviderWriteRequest(
                "openai-image",
                "renamed",
                "GENERIC_HTTP",
                status,
                "https://example.com",
                "NONE",
                null,
                null,
                null,
                "/v1/images",
                "POST",
                null,
                null,
                null,
                null,
                "SYNC",
                requestTemplateJson,
                responseMappingJson,
                extraConfigJson,
                15000,
                null);
    }

    @Test
    void createAcceptsBearerHeaderQueryAndAsyncConfig() {
        when(providerMapper.insert(any(GenerationProviderEntity.class))).thenReturn(1);

        catalogService.createProvider(authRequest("BEARER", null, null, "GENERATION_BEARER_KEY", "SYNC", null, null));
        catalogService.createProvider(authRequest("HEADER", " X-API-Key ", null, "GENERATION_HEADER_KEY", "SYNC", null, null));
        catalogService.createProvider(authRequest("QUERY", null, " access_token ", "GENERATION_QUERY_KEY", "SYNC", null, null));
        catalogService.createProvider(authRequest(
                "NONE", null, null, null, "ASYNC", " /v1/jobs/{{providerTaskId}} ", " GET "));

        ArgumentCaptor<GenerationProviderEntity> captor = ArgumentCaptor.forClass(GenerationProviderEntity.class);
        verify(providerMapper, org.mockito.Mockito.times(4)).insert(captor.capture());
        java.util.List<GenerationProviderEntity> saved = captor.getAllValues();
        assertThat(saved.get(0).getAuthType()).isEqualTo("BEARER");
        assertThat(saved.get(0).getCredentialEnvName()).isEqualTo("GENERATION_BEARER_KEY");
        assertThat(saved.get(0).getAuthHeaderName()).isNull();
        assertThat(saved.get(1).getAuthHeaderName()).isEqualTo("X-API-Key");
        assertThat(saved.get(1).getCredentialEnvName()).isEqualTo("GENERATION_HEADER_KEY");
        assertThat(saved.get(2).getAuthQueryName()).isEqualTo("access_token");
        assertThat(saved.get(2).getCredentialEnvName()).isEqualTo("GENERATION_QUERY_KEY");
        assertThat(saved.get(3).getExecutionMode()).isEqualTo("ASYNC");
        assertThat(saved.get(3).getQueryPath()).isEqualTo("/v1/jobs/{{providerTaskId}}");
        assertThat(saved.get(3).getQueryMethod()).isEqualTo("GET");
        assertThat(saved.get(3).getCredentialEnvName()).isNull();
    }

    @Test
    void createRejectsAuthAndAsyncConfigGaps() {
        assertRejected(authRequest("HEADER", " ", null, "GENERATION_HEADER_KEY", "SYNC", null, null),
                "GENERATION_PROVIDER_AUTH_HEADER_REQUIRED");
        assertRejected(authRequest("BEARER", null, null, " ", "SYNC", null, null),
                "GENERATION_PROVIDER_CREDENTIAL_ENV_REQUIRED");
        assertRejected(authRequest("HEADER", "X-API-Key", null, null, "SYNC", null, null),
                "GENERATION_PROVIDER_CREDENTIAL_ENV_REQUIRED");
        assertRejected(authRequest("QUERY", null, null, "GENERATION_QUERY_KEY", "SYNC", null, null),
                "GENERATION_PROVIDER_AUTH_QUERY_REQUIRED");
        assertRejected(authRequest("QUERY", null, "token", "openai-key", "SYNC", null, null),
                "GENERATION_PROVIDER_CREDENTIAL_ENV_INVALID");
        assertRejected(authRequest(
                        "BEARER", null, null, "GENERATION_CREDENTIAL_ENCRYPTION_KEY", "SYNC", null, null),
                "GENERATION_PROVIDER_CREDENTIAL_ENV_INVALID");
        assertRejected(authRequest(
                        "NONE", null, null, "GENERATION_CREDENTIAL_ENCRYPTION_KEY", "SYNC", null, null),
                "GENERATION_PROVIDER_CREDENTIAL_ENV_INVALID");
        assertRejected(authRequest("NONE", null, null, null, "ASYNC", null, "GET"),
                "GENERATION_PROVIDER_QUERY_PATH_REQUIRED");
        assertRejected(authRequest("NONE", null, null, null, "ASYNC", "/v1/jobs", " "),
                "GENERATION_PROVIDER_QUERY_METHOD_REQUIRED");
        assertRejected(authRequest("NONE", null, null, null, "ASYNC", "/v1/jobs", "DELETE"),
                "GENERATION_PROVIDER_QUERY_METHOD_INVALID");
        assertRejected(authRequest("NONE", null, null, null, "ASYNC", "https://evil.example/jobs", "GET"),
                "GENERATION_PROVIDER_PATH_INVALID");
        verify(providerMapper, never()).insert(any(GenerationProviderEntity.class));
    }

    @Test
    void createWithApiKeyStoresCiphertextAndDoesNotReturnSecret() throws Exception {
        when(providerMapper.insert(any(GenerationProviderEntity.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, GenerationProviderEntity.class).setId(11L);
            return 1;
        });
        String secret = "unit-test-provider-secret";

        GenerationProviderView view = catalogService.createProvider(authRequest(
                "BEARER", null, null, null, "SYNC", null, null, secret));

        ArgumentCaptor<GenerationProviderEntity> captor = ArgumentCaptor.forClass(GenerationProviderEntity.class);
        verify(providerMapper).insert(captor.capture());
        String stored = captor.getValue().getCredentialCiphertext();
        assertThat(stored).startsWith("enc:v1:").doesNotContain(secret);
        assertThat(captor.getValue().getCredentialEnvName()).isNull();
        assertThat(credentialCipher.decrypt(stored)).isEqualTo(secret);
        assertThat(view.credentialConfigured()).isTrue();
        String json = new ObjectMapper().writeValueAsString(view);
        assertThat(json).contains("\"credentialConfigured\":true");
        assertThat(json).doesNotContain(secret).doesNotContain("enc:v1:").doesNotContain("apiKey").doesNotContain("credentialCiphertext");
    }

    @Test
    void updateWithoutApiKeyKeepsStoredCredential() {
        GenerationProviderEntity stored = storedProvider();
        stored.setCredentialCiphertext("enc:v1:preserved");
        stored.setCredentialEnvName("GENERATION_BEARER_KEY");
        when(providerMapper.selectById(7L)).thenReturn(stored);

        GenerationProviderView view = catalogService.updateProvider(
                7L, authRequest("BEARER", null, null, "GENERATION_BEARER_KEY", "SYNC", null, null));

        ArgumentCaptor<GenerationProviderEntity> captor = ArgumentCaptor.forClass(GenerationProviderEntity.class);
        verify(providerMapper).updateById(captor.capture());
        assertThat(captor.getValue().getCredentialCiphertext()).isEqualTo("enc:v1:preserved");
        assertThat(view.credentialConfigured()).isTrue();
        assertThat(view.toString()).doesNotContain("enc:v1:preserved");
        verify(providerMapper, never()).update(isNull(), any());
    }

    @Test
    void explicitBlankApiKeyClearsStoredCredential() {
        GenerationProviderEntity stored = storedProvider();
        stored.setCredentialCiphertext("enc:v1:preserved");
        when(providerMapper.selectById(7L)).thenReturn(stored);

        GenerationProviderView view = catalogService.updateProvider(
                7L, authRequest("BEARER", null, null, "GENERATION_BEARER_KEY", "SYNC", null, null, "  "));

        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(providerMapper).update(isNull(), captor.capture());
        assertThat(((LambdaUpdateWrapper<?>) captor.getValue()).getSqlSet()).contains("credential_ciphertext");
        assertThat(view.credentialConfigured()).isFalse();
        assertThat(view.toString()).doesNotContain("enc:v1:preserved");
    }

    @Test
    void clearingApiKeyWithoutEnvOrStoredSecretIsRejected() {
        GenerationProviderEntity stored = storedProvider();
        stored.setCredentialCiphertext("enc:v1:preserved");
        when(providerMapper.selectById(7L)).thenReturn(stored);

        assertThatThrownBy(() -> catalogService.updateProvider(
                7L, authRequest("BEARER", null, null, " ", "SYNC", null, null, "")))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_PROVIDER_CREDENTIAL_ENV_REQUIRED");
        verify(providerMapper, never()).updateById(any(GenerationProviderEntity.class));
        assertThat(stored.getCredentialCiphertext()).isEqualTo("enc:v1:preserved");
    }

    @Test
    void createSub2ApiMediaRequiresBearerAsyncAndPlatform() {
        when(providerMapper.insert(any(GenerationProviderEntity.class))).thenReturn(1);

        catalogService.createProvider(sub2Request("BEARER", "ASYNC", "{\"platform\":\"grok\"}"));
        ArgumentCaptor<GenerationProviderEntity> captor = ArgumentCaptor.forClass(GenerationProviderEntity.class);
        verify(providerMapper).insert(captor.capture());
        assertThat(captor.getValue().getAdapterCode()).isEqualTo("SUB2API_MEDIA");
        assertThat(captor.getValue().getExtraConfigJson()).contains("grok");

        assertRejected(sub2Request("HEADER", "ASYNC", "{\"platform\":\"openai\"}"), "GENERATION_PROVIDER_AUTH_UNSUPPORTED");
        assertRejected(sub2Request("BEARER", "SYNC", "{\"platform\":\"openai\"}"), "GENERATION_EXECUTION_MODE_UNSUPPORTED");
        assertRejected(sub2Request("BEARER", "ASYNC", "{}"), "GENERATION_PROTOCOL_UNSUPPORTED");
    }

    @Test
    void changingSub2PlatformMergesStoredPrivateConfigWithoutReturningIt() {
        GenerationProviderEntity stored = storedSub2Provider();
        when(providerMapper.selectById(7L)).thenReturn(stored);

        GenerationProviderView view = catalogService.updateProvider(
                7L, sub2Request("BEARER", "ASYNC", "{\"platform\":\"openai\"}"));

        ArgumentCaptor<GenerationProviderEntity> captor = ArgumentCaptor.forClass(GenerationProviderEntity.class);
        verify(providerMapper).updateById(captor.capture());
        assertThat(captor.getValue().getExtraConfigJson()).contains("openai", "idempotencyHeader", "X-Request-Id");
        assertThat(view.sub2Platform()).isEqualTo("openai");
        assertThat(view.toString()).doesNotContain("X-Request-Id");
        assertThat(view.toString()).doesNotContain("private-provider-option");
    }

    @Test
    void sub2PlatformConfigCannotBeExplicitlyCleared() {
        when(providerMapper.selectById(7L)).thenReturn(storedSub2Provider());

        assertThatThrownBy(() -> catalogService.updateProvider(7L, sub2Request("BEARER", "ASYNC", "")))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_PROTOCOL_UNSUPPORTED");

        verify(providerMapper, never()).updateById(any(GenerationProviderEntity.class));
    }

    private static GenerationProviderEntity storedSub2Provider() {
        GenerationProviderEntity entity = new GenerationProviderEntity();
        entity.setId(7L);
        entity.setAdapterCode("SUB2API_MEDIA");
        entity.setExtraConfigJson("{\"platform\":\"grok\",\"idempotencyHeader\":\"X-Request-Id\",\"private-provider-option\":\"private-value\"}");
        return entity;
    }

    private void assertRejected(GenerationProviderWriteRequest request, String code) {
        assertThatThrownBy(() -> catalogService.createProvider(request))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo(code);
    }

    private static GenerationProviderWriteRequest authRequest(
            String authType,
            String authHeaderName,
            String authQueryName,
            String credentialEnvName,
            String executionMode,
            String queryPath,
            String queryMethod) {
        return authRequest(authType, authHeaderName, authQueryName, credentialEnvName, executionMode, queryPath, queryMethod, null);
    }

    private static GenerationProviderWriteRequest authRequest(
            String authType,
            String authHeaderName,
            String authQueryName,
            String credentialEnvName,
            String executionMode,
            String queryPath,
            String queryMethod,
            String apiKey) {
        return new GenerationProviderWriteRequest(
                "openai-image",
                "renamed",
                "GENERIC_HTTP",
                "ENABLED",
                "https://example.com",
                authType,
                authHeaderName,
                authQueryName,
                credentialEnvName,
                "/v1/images",
                "POST",
                queryPath,
                queryMethod,
                null,
                null,
                executionMode,
                null,
                null,
                null,
                15000,
                apiKey);
    }

    private static GenerationProviderWriteRequest sub2Request(String authType, String executionMode, String extraConfigJson) {
        return new GenerationProviderWriteRequest(
                "sub2-media",
                "Sub2API",
                "SUB2API_MEDIA",
                "ENABLED",
                "https://gateway.example/v1",
                authType,
                "HEADER".equals(authType) ? "X-Api-Key" : null,
                null,
                "GENERATION_SUB2_KEY",
                "/images/generations/async",
                "POST",
                "/images/tasks/{{providerTaskId}}",
                "GET",
                null,
                null,
                executionMode,
                null,
                null,
                extraConfigJson,
                15000,
                null);
    }

    private static GenerationModelWriteRequest modelRequest(
            String defaultParamsJson, String extraConfigJson, String status, int priceFen) {
        return new GenerationModelWriteRequest(
                3L, "image-basic", "renamed model", "IMAGE", status, priceFen, 2000, defaultParamsJson, extraConfigJson);
    }

    @Test
    void probeUserModelsFiltersCredentialEchoAndControlChars() throws Exception {
        String secret = "sk-probe-secret-9876";
        String b64 = java.util.Base64.getEncoder().encodeToString(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        GenerationProviderEntity provider = new GenerationProviderEntity();
        provider.setId(21L);
        provider.setOwnerUserId(5L);
        provider.setStatus("ENABLED");
        when(providerMapper.selectById(21L)).thenReturn(provider);
        when(credentialResolver.resolve(provider)).thenReturn(secret);
        when(modelProbeClient.fetchModels(provider, secret, "/models")).thenReturn(new ObjectMapper().readTree("""
                {"data":[
                  {"id":"echo-sk-probe-secret-9876","name":"bad"},
                  {"id":"b64-%s","name":"bad2"},
                  {"id":"gpt-image-2\\n\\r","name":"Model %s"},
                  {"id":"grok-imagine-video","name":"Grok\\u0007 Video"}
                ]}
                """.formatted(b64, secret)));

        java.util.List<GenerationModelProbeView> models = catalogService.probeUserModels(5L, 21L);

        assertThat(models).hasSize(2);
        assertThat(models.get(0).code()).isEqualTo("gpt-image-2");
        assertThat(models.get(0).displayName()).isEqualTo("gpt-image-2");
        assertThat(models.get(1).code()).isEqualTo("grok-imagine-video");
        assertThat(models.get(1).displayName()).isEqualTo("Grok Video");
        assertThat(models.toString()).doesNotContain(secret).doesNotContain(b64);
    }

    @Test
    void freezesProviderAndModelKeyFieldsWhileActiveTasksExist() {
        GenerationProviderEntity stored = storedSub2Provider();
        stored.setCode("sub2-media");
        stored.setName("Sub2API");
        stored.setStatus("ENABLED");
        stored.setBaseUrl("https://gateway.example/v1");
        stored.setAuthType("BEARER");
        stored.setCredentialEnvName("GENERATION_SUB2_KEY");
        stored.setSubmitPath("/images/generations/async");
        stored.setSubmitMethod("POST");
        stored.setQueryPath("/images/tasks/{{providerTaskId}}");
        stored.setQueryMethod("GET");
        stored.setExecutionMode("ASYNC");
        when(providerMapper.selectById(7L)).thenReturn(stored);
        when(taskMapper.selectCount(any())).thenReturn(1L);

        assertThatThrownBy(() -> catalogService.updateProvider(
                7L, sub2Request("BEARER", "ASYNC", "{\"platform\":\"openai\"}")))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_PROVIDER_IN_USE");
        verify(providerMapper, never()).updateById(any(GenerationProviderEntity.class));

        GenerationModelEntity model = storedModel();
        model.setProviderId(3L);
        model.setCode("image-basic");
        model.setMediaType("IMAGE");
        when(modelMapper.selectById(9L)).thenReturn(model);
        when(providerMapper.selectById(3L)).thenReturn(storedProvider());

        assertThatThrownBy(() -> catalogService.updateModel(
                9L, new GenerationModelWriteRequest(3L, "image-changed", "renamed", "IMAGE", "ENABLED", 100, 2000, null, null)))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_MODEL_IN_USE");

        catalogService.updateModel(9L, modelRequest(null, null, "DISABLED", 350));
        verify(modelMapper).updateById(any(GenerationModelEntity.class));
    }

    @Test
    void saveUserProviderExplicitlyClearsStoredCiphertextWhenBlankKeySubmitted() {
        GenerationProviderEntity existing = new GenerationProviderEntity();
        existing.setId(31L);
        existing.setOwnerUserId(5L);
        existing.setCode("USER_5");
        existing.setCredentialCiphertext("enc:v1:old-secret");
        when(providerMapper.selectList(any())).thenReturn(java.util.List.of(existing));

        var view = catalogService.saveUserProvider(5L, new UserGenerationProviderWriteRequest(
                "My Provider",
                "https://gateway.example/v1",
                "",
                "NONE",
                null,
                null,
                "SUB2API_MEDIA",
                "openai",
                "ENABLED"));

        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(providerMapper).update(isNull(), captor.capture());
        assertThat(((LambdaUpdateWrapper<?>) captor.getValue()).getSqlSet()).contains("credential_ciphertext");
        assertThat(view.credentialConfigured()).isFalse();
    }
}
