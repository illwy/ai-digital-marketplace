package com.aidigital.marketplace.generation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import com.aidigital.marketplace.generation.api.dto.CreateGenerationTaskRequest;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaProviderAdapterRegistry;
import com.aidigital.marketplace.generation.infrastructure.adapter.ProviderCredentialResolver;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationModelEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;
import com.aidigital.marketplace.generation.infrastructure.mapper.GenerationAssetMapper;
import com.aidigital.marketplace.generation.infrastructure.mapper.GenerationTaskMapper;
import com.aidigital.marketplace.shared.web.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class GenerationTaskServiceTest {

    @Mock
    private GenerationTaskMapper taskMapper;
    @Mock
    private GenerationAssetMapper assetMapper;
    @Mock
    private GenerationCatalogService catalogService;
    @Mock
    private GenerationTaskQueue taskQueue;
    @Spy
    private GenerationSettlement settlement = new NoOpGenerationSettlement();
    @Spy
    private GenerationJsons jsons = new GenerationJsons(new ObjectMapper());
    @Mock
    private MediaProviderAdapterRegistry adapterRegistry;
    @Mock
    private ProviderCredentialResolver credentialResolver;

    @InjectMocks
    private GenerationTaskService taskService;

    @Mock
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Test
    void createPersistsQueuedTaskAndEnqueues() {
        stubEnabledCatalog();
        when(taskMapper.insert(any(GenerationTaskEntity.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, GenerationTaskEntity.class).setId(41L);
            return 1;
        });
        CreateGenerationTaskRequest request = new CreateGenerationTaskRequest(3L, "a cat", "blur", Map.of("seed", 12));

        var view = taskService.create(8L, request);

        ArgumentCaptor<GenerationTaskEntity> captor = ArgumentCaptor.forClass(GenerationTaskEntity.class);
        verify(taskMapper).insert(captor.capture());
        GenerationTaskEntity saved = captor.getValue();
        assertThat(saved.getUserId()).isEqualTo(8L);
        assertThat(saved.getStatus()).isEqualTo("QUEUED");
        assertThat(saved.getMediaType()).isEqualTo("IMAGE");
        assertThat(saved.getQuotedPriceFen()).isEqualTo(199);
        assertThat(saved.getSettlementStatus()).isEqualTo("QUOTED");
        assertThat(saved.getParamsJson()).contains("seed");
        assertThat(view.id()).isEqualTo(41L);
        verify(taskQueue).enqueue(41L, saved.getTaskNo());
        verify(settlement).quote(any(GenerationTaskEntity.class));
    }

    @Test
    void createRejectsBlankPrompt() {
        stubEnabledCatalog();
        assertThatThrownBy(() -> taskService.create(8L, new CreateGenerationTaskRequest(3L, "  ", null, Map.of())))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_PROMPT_REQUIRED");
        verify(taskMapper, never()).insert(any(GenerationTaskEntity.class));
    }

    @Test
    void createRejectsOversizedPrompt() {
        stubEnabledCatalog();
        String prompt = "x".repeat(21);
        assertThatThrownBy(() -> taskService.create(8L, new CreateGenerationTaskRequest(3L, prompt, null, null)))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_PROMPT_TOO_LONG");
    }

    @Test
    void createRejectsNestedExtraParams() {
        stubEnabledCatalog();
        assertThatThrownBy(() -> taskService.create(8L, new CreateGenerationTaskRequest(3L, "cat", null, Map.of("oops", Map.of("a", 1)))))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_PARAMS_INVALID");
    }

    @Test
    void getMineHidesOtherUsers() {
        GenerationTaskEntity task = new GenerationTaskEntity();
        task.setId(5L);
        task.setUserId(2L);
        when(taskMapper.selectById(5L)).thenReturn(task);

        assertThatThrownBy(() -> taskService.getMine(8L, 5L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(api.getCode()).isEqualTo("GENERATION_TASK_NOT_FOUND");
                });
    }

    @Test
    void cancelRejectsTerminalTask() {
        when(transactionManager.getTransaction(any())).thenReturn(new org.springframework.transaction.support.SimpleTransactionStatus());
        GenerationTaskEntity task = new GenerationTaskEntity();
        task.setId(7L);
        task.setUserId(8L);
        task.setStatus("SUCCEEDED");
        when(taskMapper.selectById(7L)).thenReturn(task);

        assertThatThrownBy(() -> taskService.cancel(8L, 7L))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_TASK_NOT_CANCELLABLE");
    }

    private static GenerationModelEntity model() {
        GenerationModelEntity model = new GenerationModelEntity();
        model.setId(3L);
        model.setProviderId(9L);
        model.setCode("image-v1");
        model.setName("图片模型");
        model.setMediaType("IMAGE");
        model.setStatus("ENABLED");
        model.setPriceFen(199);
        model.setMaxPromptLength(20);
        return model;
    }

    private static GenerationProviderEntity provider() {
        GenerationProviderEntity provider = new GenerationProviderEntity();
        provider.setId(9L);
        provider.setCode("generic");
        provider.setStatus("ENABLED");
        provider.setAdapterCode("GENERIC_HTTP");
        return provider;
    }

    private void stubEnabledCatalog() {
        when(catalogService.requireEnabledModel(3L)).thenReturn(model());
        when(catalogService.requireEnabledProvider(9L)).thenReturn(provider());
    }
}
