package com.aidigital.marketplace.generation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;

import com.aidigital.marketplace.generation.config.GenerationProperties;
import com.aidigital.marketplace.generation.infrastructure.adapter.GenerationHttpUrlGuard;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaAssetDraft;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaProviderAdapterRegistry;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaProviderAdapter;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaProviderException;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaProviderResult;
import com.aidigital.marketplace.generation.infrastructure.adapter.ProviderCredentialResolver;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationModelEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationAssetEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;
import com.aidigital.marketplace.generation.infrastructure.mapper.GenerationAssetMapper;
import com.aidigital.marketplace.generation.infrastructure.mapper.GenerationTaskMapper;
import com.aidigital.marketplace.shared.web.ApiException;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class GenerationTaskProcessorTest {

    @BeforeAll
    static void initMybatisLambdaMetadata() {
        Configuration configuration = new Configuration();
        configuration.setMapUnderscoreToCamelCase(true);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(configuration, ""), GenerationTaskEntity.class);
    }

    @Mock
    private GenerationTaskMapper taskMapper;
    @Mock
    private GenerationAssetMapper assetMapper;
    @Mock
    private GenerationCatalogService catalogService;
    @Mock
    private MediaProviderAdapterRegistry adapterRegistry;
    @Mock
    private ProviderCredentialResolver credentialResolver;
    @Spy
    private GenerationHttpUrlGuard urlGuard = new GenerationHttpUrlGuard(allowPrivate());
    @Spy
    private GenerationJsons jsons = new GenerationJsons(new ObjectMapper());
    @Spy
    private GenerationSettlement settlement = new NoOpGenerationSettlement();
    @Spy
    private GenerationProperties properties = allowPrivate();
    @Mock
    private PlatformTransactionManager transactionManager;

    @InjectMocks
    private GenerationTaskProcessor processor;

    @org.junit.jupiter.api.BeforeEach
    void stubTx() {
        when(transactionManager.getTransaction(any(TransactionDefinition.class))).thenReturn(new SimpleTransactionStatus());
    }

    @Test
    void applyResultPersistsSafeAssetsOnSuccess() {
        GenerationTaskEntity task = runningTask();
        when(taskMapper.selectById(11L)).thenReturn(task);
        when(taskMapper.update(any(), any())).thenReturn(1);
        ObjectNode extras = new ObjectMapper().createObjectNode();
        extras.put("rawVendorField", "keep-as-json");
        MediaProviderResult result = new MediaProviderResult(
                "SUCCEEDED",
                "job-9",
                "done",
                null,
                null,
                // Use loopback only with the explicitly permissive test guard so the test does not depend on external DNS.
                List.of(new MediaAssetDraft("http://127.0.0.1/a.png", "image/png", 64, 64, null)),
                extras,
                200,
                "https://api.example.com/jobs",
                "{}");

        processor.applyResult(11L, provider("SYNC"), result);

        ArgumentCaptor<GenerationAssetEntity> captor = ArgumentCaptor.forClass(GenerationAssetEntity.class);
        verify(assetMapper).insert(captor.capture());
        assertThat(captor.getValue().getUrl()).isEqualTo("http://127.0.0.1/a.png");
        assertThat(captor.getValue().getUserId()).isEqualTo(8L);
        verify(settlement).capture(task);
    }

    @Test
    void applyResultSkipsUnsafeAssetUrls() {
        GenerationTaskEntity task = runningTask();
        when(taskMapper.selectById(11L)).thenReturn(task);
        when(taskMapper.update(any(), any())).thenReturn(1);
        MediaProviderResult result = new MediaProviderResult(
                "SUCCEEDED",
                "job-9",
                "done",
                null,
                null,
                List.of(new MediaAssetDraft("http://127.0.0.1/secret.png", "image/png", null, null, null)),
                new ObjectMapper().createObjectNode(),
                200,
                "https://api.example.com/jobs",
                "{}");
        GenerationHttpUrlGuard strictGuard = new GenerationHttpUrlGuard(strict());
        GenerationTaskProcessor strictProcessor = new GenerationTaskProcessor(
                taskMapper, assetMapper, catalogService, adapterRegistry, credentialResolver, strictGuard, jsons, settlement, strict(), transactionManager);

        strictProcessor.applyResult(11L, provider("SYNC"), result);

        verify(assetMapper, never()).insert(any(GenerationAssetEntity.class));
        verify(settlement, never()).capture(task);
    }

    @Test
    void applyResultDoesNotLeaveDispatchingWhenUnmapped() {
        GenerationTaskEntity task = dispatchingTask();
        when(taskMapper.selectById(11L)).thenReturn(task);
        when(taskMapper.update(any(), any())).thenReturn(1);
        MediaProviderResult result = MediaProviderResult.unmapped(200, "https://api.example.com/jobs", "{}", new ObjectMapper().createObjectNode());

        processor.applyResult(11L, provider("ASYNC"), result);

        verify(taskMapper, org.mockito.Mockito.atLeastOnce()).update(any(), any(LambdaUpdateWrapper.class));
        verify(settlement, never()).release(task);
        verify(assetMapper, never()).insert(any(GenerationAssetEntity.class));
    }

    @Test
    void expiredDispatchingWithoutProviderTaskIdStopsWithoutReleasingUnknownSettlement() {
        GenerationTaskEntity task = dispatchingTask();
        task.setLeaseUntil(LocalDateTime.now().minusSeconds(1));
        when(taskMapper.selectById(11L)).thenReturn(task);
        when(taskMapper.update(any(), any())).thenReturn(1);

        assertThat(processor.claim(11L)).isNull();

        verify(settlement, never()).release(task);
        assertUpdateContains("FAILED", "GENERATION_SUBMISSION_UNKNOWN");
    }

    @Test
    void staleWorkerFailureCannotReleaseOrOverwriteNewLease() {
        GenerationTaskEntity task = runningTask();
        task.setLeaseOwner("new-owner");
        when(taskMapper.selectById(11L)).thenReturn(task);
        when(taskMapper.update(any(), any())).thenReturn(0);

        processor.fail(11L, "GENERATION_PROVIDER_REQUEST_FAILED", "timeout", true, "old-owner");

        verify(settlement, never()).release(any(GenerationTaskEntity.class));
        ArgumentCaptor<LambdaUpdateWrapper> update = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(taskMapper).update(any(), update.capture());
        assertThat(update.getValue().getSqlSegment()).contains("lease_owner", "status");
        assertThat(update.getValue().getParamNameValuePairs().values()).contains("old-owner");
    }

    @Test
    void asyncRunningResponseWithoutProviderTaskIdBecomesUnknownInsteadOfResubmitting() {
        GenerationTaskEntity task = dispatchingTask();
        when(taskMapper.selectById(11L)).thenReturn(task);
        when(taskMapper.update(any(), any())).thenReturn(1);
        MediaProviderResult result = new MediaProviderResult(
                "RUNNING", null, "processing", null, null, List.of(),
                new ObjectMapper().createObjectNode(), 200, "https://api.example.com/jobs", "{}");

        processor.applyResult(11L, provider("ASYNC"), result, "lease-1");

        verify(assetMapper, never()).insert(any(GenerationAssetEntity.class));
        verify(settlement, never()).capture(task);
        assertUpdateContains("FAILED", "GENERATION_SUBMISSION_UNKNOWN");
    }

    @Test
    void futureNextRunCannotBeClaimedByDuplicateStreamMessage() {
        GenerationTaskEntity task = runningTask();
        task.setNextRunAt(LocalDateTime.now().plusMinutes(1));
        when(taskMapper.selectById(11L)).thenReturn(task);
        assertThat(processor.claim(11L)).isNull();
        verify(taskMapper, never()).update(any(), any());
    }

    @Test
    void claimUsesDifferentTokenForEveryAttemptAndAtomicExpiryCondition() {
        GenerationTaskEntity task = runningTask();
        task.setProviderTaskId("remote-1");
        when(taskMapper.selectById(11L)).thenReturn(task);
        when(taskMapper.update(any(), any())).thenReturn(1);
        processor.claim(11L);
        processor.claim(11L);
        ArgumentCaptor<LambdaUpdateWrapper> updates = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(taskMapper, org.mockito.Mockito.times(2)).update(any(), updates.capture());
        var tokens = updates.getAllValues().stream().map(w -> {
            assertThat(w.getSqlSegment()).contains("lease_until", "next_run_at");
            return w.getParamNameValuePairs().values().stream()
                    .filter(v -> v instanceof String && v.toString().matches("[a-f0-9-]{36}"))
                    .findFirst().orElseThrow();
        }).toList();
        assertThat(tokens.get(0)).isNotEqualTo(tokens.get(1));
    }

    @Test
    void submitGatewayFailureIsUnknownAndDoesNotRelease() {
        when(taskMapper.selectById(11L)).thenReturn(dispatchingTask());
        when(taskMapper.update(any(), any())).thenReturn(1);
        processor.applyResult(11L, provider("ASYNC"),
                MediaProviderResult.unmapped(502, "", "", new ObjectMapper().createObjectNode()), "lease");
        assertUpdateContains("FAILED", "GENERATION_SUBMISSION_UNKNOWN");
        verify(settlement, never()).release(any());
    }

    @Test
    void queryFailurePreservesRunningAndRemoteIdForRetry() {
        GenerationTaskEntity task = runningTask();
        task.setProviderTaskId("remote-1");
        when(taskMapper.selectById(11L)).thenReturn(task);
        when(taskMapper.update(any(), any())).thenReturn(1);
        processor.fail(11L, "GENERATION_PROVIDER_REQUEST_FAILED", "query failed", false, "lease");
        assertUpdateContains("RUNNING", "GENERATION_PROVIDER_REQUEST_FAILED");
        verify(settlement, never()).release(any());
    }

    @Test
    void preflightFailureFailsAndReleasesSettlement() {
        GenerationTaskEntity queued = dispatchingTask();
        queued.setStatus("QUEUED");
        queued.setProviderId(9L);
        queued.setModelId(3L);
        GenerationTaskEntity dispatching = dispatchingTask();
        dispatching.setProviderId(9L);
        dispatching.setLeaseOwner("lease-preflight");
        when(taskMapper.selectById(11L)).thenReturn(queued, dispatching, dispatching);
        when(taskMapper.update(any(), any())).thenReturn(1);
        GenerationProviderEntity upstream = provider("ASYNC");
        when(catalogService.requireEnabledProvider(9L)).thenReturn(upstream);
        when(catalogService.requireModel(3L)).thenReturn(new GenerationModelEntity());
        when(credentialResolver.resolve(upstream)).thenReturn("local-test-key");
        MediaProviderAdapter adapter = mock(MediaProviderAdapter.class);
        when(adapterRegistry.require(upstream)).thenReturn(adapter);
        when(adapter.submit(any())).thenThrow(new MediaProviderException("GENERATION_PROTOCOL_UNSUPPORTED", "平台无效"));

        processor.process(11L);

        verify(settlement).release(dispatching);
        ArgumentCaptor<LambdaUpdateWrapper> updates = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(taskMapper, org.mockito.Mockito.atLeastOnce()).update(any(), updates.capture());
        assertThat(updates.getAllValues().get(updates.getAllValues().size() - 1).getParamNameValuePairs().values())
                .contains("FAILED", "GENERATION_PROTOCOL_UNSUPPORTED");
    }

    @Test
    void transportFailureOnSubmitStaysUnknownWithoutRelease() {
        GenerationTaskEntity queued = dispatchingTask();
        queued.setStatus("QUEUED");
        queued.setProviderId(9L);
        queued.setModelId(3L);
        GenerationTaskEntity dispatching = dispatchingTask();
        dispatching.setProviderId(9L);
        dispatching.setLeaseOwner("lease-transport");
        when(taskMapper.selectById(11L)).thenReturn(queued, dispatching, dispatching);
        when(taskMapper.update(any(), any())).thenReturn(1);
        GenerationProviderEntity upstream = provider("ASYNC");
        when(catalogService.requireEnabledProvider(9L)).thenReturn(upstream);
        when(catalogService.requireModel(3L)).thenReturn(new GenerationModelEntity());
        when(credentialResolver.resolve(upstream)).thenReturn("local-test-key");
        MediaProviderAdapter adapter = mock(MediaProviderAdapter.class);
        when(adapterRegistry.require(upstream)).thenReturn(adapter);
        when(adapter.submit(any())).thenThrow(new MediaProviderException("GENERATION_PROVIDER_REQUEST_FAILED", "上游请求失败"));

        processor.process(11L);

        verify(settlement, never()).release(any());
        ArgumentCaptor<LambdaUpdateWrapper> updates = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(taskMapper, org.mockito.Mockito.atLeastOnce()).update(any(), updates.capture());
        assertThat(updates.getAllValues().get(updates.getAllValues().size() - 1).getParamNameValuePairs().values())
                .contains("FAILED", "GENERATION_SUBMISSION_UNKNOWN");
    }

    @Test
    void catalogPreflightApiExceptionFailsAndReleasesBeforeSubmission() {
        GenerationTaskEntity queued = dispatchingTask();
        queued.setStatus("QUEUED");
        queued.setProviderId(9L);
        queued.setModelId(3L);
        GenerationTaskEntity dispatching = dispatchingTask();
        dispatching.setProviderId(9L);
        dispatching.setLeaseOwner("lease-preflight-api");
        when(taskMapper.selectById(11L)).thenReturn(queued, dispatching, dispatching);
        when(taskMapper.update(any(), any())).thenReturn(1);
        when(catalogService.requireEnabledProvider(9L))
                .thenThrow(new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_URL_FORBIDDEN", "内网地址不允许"));

        processor.process(11L);

        verify(settlement).release(dispatching);
        verify(adapterRegistry, never()).require(any());
        verify(credentialResolver, never()).resolve(any());
        ArgumentCaptor<LambdaUpdateWrapper> updates = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(taskMapper, org.mockito.Mockito.atLeast(2)).update(any(), updates.capture());
        assertThat(updates.getAllValues().get(updates.getAllValues().size() - 1).getParamNameValuePairs().values())
                .contains("FAILED", "GENERATION_URL_FORBIDDEN");
    }

    @Test
    void unmappedPollWithKnownProviderIdFailsAndReleasesInsteadOfStayingRunning() {
        GenerationTaskEntity task = runningTask();
        task.setProviderTaskId("remote-9");
        when(taskMapper.selectById(11L)).thenReturn(task);
        when(taskMapper.update(any(), any())).thenReturn(1);
        MediaProviderResult result = new MediaProviderResult(
                null,
                "remote-9",
                "new-unknown-state",
                "GENERATION_PROVIDER_STATUS_UNKNOWN",
                "上游返回未知状态",
                List.of(),
                new ObjectMapper().createObjectNode(),
                200,
                "https://api.example.com/videos/remote-9",
                "{}");

        processor.applyResult(11L, provider("ASYNC"), result, "lease-query");

        assertUpdateContains("FAILED", "GENERATION_PROVIDER_STATUS_UNKNOWN");
        verify(settlement).release(task);
    }

    @Test
    void sub2ApiSubmission2xxMalformedOrOversizedTriggersUnknownWithoutReleasingSettlement() {
        GenerationTaskEntity task = dispatchingTask();
        when(taskMapper.selectById(11L)).thenReturn(task);
        when(taskMapper.update(any(), any())).thenReturn(1);
        MediaProviderResult result = new MediaProviderResult(
                null,
                null,
                null,
                "GENERATION_RESPONSE_TOO_LARGE",
                "上游响应超过可保存的大小",
                List.of(),
                new ObjectMapper().createObjectNode(),
                200,
                "https://api.example.com/v1/images/generations",
                "{}");

        processor.applyResult(11L, provider("ASYNC"), result, "lease-submit");

        assertUpdateContains("FAILED", "GENERATION_SUBMISSION_UNKNOWN");
        verify(settlement, never()).release(task);
    }

    private void assertUpdateContains(String status, String code) {
        ArgumentCaptor<LambdaUpdateWrapper> update = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(taskMapper).update(any(), update.capture());
        update.getValue().getSqlSegment();
        assertThat(update.getValue().getParamNameValuePairs().values()).contains(status, code);
    }

    private static GenerationTaskEntity runningTask() {
        GenerationTaskEntity task = new GenerationTaskEntity();
        task.setId(11L);
        task.setUserId(8L);
        task.setStatus("RUNNING");
        task.setMediaType("IMAGE");
        task.setAttempts(1);
        return task;
    }

    private static GenerationTaskEntity dispatchingTask() {
        GenerationTaskEntity task = runningTask();
        task.setStatus("DISPATCHING");
        return task;
    }

    private static GenerationProviderEntity provider(String mode) {
        GenerationProviderEntity provider = new GenerationProviderEntity();
        provider.setId(9L);
        provider.setExecutionMode(mode);
        provider.setAdapterCode("GENERIC_HTTP");
        return provider;
    }

    private static GenerationProperties allowPrivate() {
        GenerationProperties properties = new GenerationProperties();
        properties.setAllowPrivateAddresses(true);
        properties.setHttpsOnly(false);
        properties.setMaxRawJsonChars(2048);
        return properties;
    }

    private static GenerationProperties strict() {
        GenerationProperties properties = new GenerationProperties();
        properties.setAllowPrivateAddresses(false);
        properties.setHttpsOnly(true);
        properties.setMaxRawJsonChars(2048);
        return properties;
    }
}
