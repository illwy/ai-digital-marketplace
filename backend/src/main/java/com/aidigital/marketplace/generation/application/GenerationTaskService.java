package com.aidigital.marketplace.generation.application;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.aidigital.marketplace.generation.api.dto.CreateGenerationTaskRequest;
import com.aidigital.marketplace.generation.api.dto.GenerationAssetView;
import com.aidigital.marketplace.generation.api.dto.GenerationTaskView;
import com.aidigital.marketplace.generation.domain.GenerationMediaType;
import com.aidigital.marketplace.generation.domain.GenerationTaskStatus;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaCancelCommand;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaProviderAdapter;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaProviderAdapterRegistry;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaProviderException;
import com.aidigital.marketplace.generation.infrastructure.adapter.ProviderCredentialResolver;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationAssetEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationModelEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;
import com.aidigital.marketplace.generation.infrastructure.mapper.GenerationAssetMapper;
import com.aidigital.marketplace.generation.infrastructure.mapper.GenerationTaskMapper;
import com.aidigital.marketplace.shared.application.BizNos;
import com.aidigital.marketplace.shared.web.ApiException;
import com.aidigital.marketplace.shared.web.ListResponse;
import com.aidigital.marketplace.shared.web.PageQuery;
import com.aidigital.marketplace.shared.web.Pagination;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

@Service
public class GenerationTaskService {

    private static final Logger log = LoggerFactory.getLogger(GenerationTaskService.class);

    private final GenerationTaskMapper taskMapper;
    private final GenerationAssetMapper assetMapper;
    private final GenerationCatalogService catalogService;
    private final GenerationTaskQueue taskQueue;
    private final GenerationSettlement settlement;
    private final GenerationJsons jsons;
    private final MediaProviderAdapterRegistry adapterRegistry;
    private final ProviderCredentialResolver credentialResolver;
    private final TransactionTemplate tx;

    public GenerationTaskService(
            GenerationTaskMapper taskMapper,
            GenerationAssetMapper assetMapper,
            GenerationCatalogService catalogService,
            @Qualifier("redisStreamGenerationTaskQueue") GenerationTaskQueue taskQueue,
            GenerationSettlement settlement,
            GenerationJsons jsons,
            MediaProviderAdapterRegistry adapterRegistry,
            ProviderCredentialResolver credentialResolver,
            PlatformTransactionManager transactionManager) {
        this.taskMapper = taskMapper;
        this.assetMapper = assetMapper;
        this.catalogService = catalogService;
        this.taskQueue = taskQueue;
        this.settlement = settlement;
        this.jsons = jsons;
        this.adapterRegistry = adapterRegistry;
        this.credentialResolver = credentialResolver;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Transactional
    public GenerationTaskView create(Long userId, CreateGenerationTaskRequest request) {
        GenerationModelEntity model = catalogService.requireEnabledModel(request.modelId());
        GenerationProviderEntity provider = catalogService.requireEnabledProvider(model.getProviderId());
        catalogService.ensureAccessible(userId, provider);
        String prompt = request.prompt() == null ? "" : request.prompt().trim();
        if (prompt.isBlank()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROMPT_REQUIRED", "提示词不能为空");
        }
        int maxPrompt = model.getMaxPromptLength() == null ? 4000 : model.getMaxPromptLength();
        if (prompt.length() > maxPrompt) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROMPT_TOO_LONG", "提示词超出长度限制");
        }
        if (!GenerationMediaType.isValid(model.getMediaType())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_MEDIA_TYPE_INVALID", "模型媒体类型无效");
        }
        LocalDateTime now = LocalDateTime.now();
        GenerationTaskEntity task = new GenerationTaskEntity();
        task.setTaskNo(BizNos.next("GEN"));
        task.setUserId(userId);
        task.setProviderId(provider.getId());
        task.setModelId(model.getId());
        task.setMediaType(model.getMediaType());
        task.setStatus(GenerationTaskStatus.QUEUED.name());
        task.setPrompt(prompt);
        task.setNegativePrompt(blankToNull(request.negativePrompt()));
        task.setParamsJson(jsons.mergeParams(model.getDefaultParamsJson(), request.extraParams()));
        task.setQuotedPriceFen(model.getPriceFen() == null ? 0 : model.getPriceFen());
        task.setAttempts(0);
        task.setNextRunAt(now);
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        settlement.quote(task);
        taskMapper.insert(task);
        try {
            taskQueue.enqueue(task.getId(), task.getTaskNo());
        } catch (RuntimeException ex) {
            log.error("Generation task {} queued in DB but Redis publish failed; worker DB poll can retry", task.getId(), ex);
            task.setErrorCode("GENERATION_QUEUE_PUBLISH_FAILED");
            task.setErrorMessage(clip("任务已保存，队列投递失败，等待补偿调度"));
            taskMapper.updateById(task);
        }
        return toView(task, model.getName(), List.of());
    }

    public ListResponse<GenerationTaskView> listMine(Long userId, String mediaType, String status, int page, int pageSize) {
        Page<GenerationTaskEntity> mp = PageQuery.of(page, pageSize);
        LambdaQueryWrapper<GenerationTaskEntity> query = new LambdaQueryWrapper<GenerationTaskEntity>()
                .eq(GenerationTaskEntity::getUserId, userId)
                .eq(mediaType != null && !mediaType.isBlank(), GenerationTaskEntity::getMediaType, mediaType)
                .eq(status != null && !status.isBlank(), GenerationTaskEntity::getStatus, status)
                .orderByDesc(GenerationTaskEntity::getId);
        Page<GenerationTaskEntity> result = taskMapper.selectPage(mp, query);
        return new ListResponse<>(toViews(result.getRecords()), Pagination.of((int) result.getCurrent(), (int) result.getSize(), result.getTotal()));
    }

    public GenerationTaskView getMine(Long userId, Long id) {
        GenerationTaskEntity task = requireMine(userId, id);
        return toView(task);
    }

    public GenerationTaskView cancel(Long userId, Long id) {
        GenerationTaskEntity task = tx.execute(status -> cancelLocally(userId, id));
        if (task != null && task.getProviderTaskId() != null && !task.getProviderTaskId().isBlank()) {
            tryCancelProvider(task);
        }
        return getMine(userId, id);
    }

    private GenerationTaskEntity cancelLocally(Long userId, Long id) {
        GenerationTaskEntity task = requireMine(userId, id);
        if (GenerationTaskStatus.isTerminal(task.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "GENERATION_TASK_NOT_CANCELLABLE", "任务已结束，无法取消");
        }
        if (!GenerationTaskStatus.canTransition(task.getStatus(), GenerationTaskStatus.CANCELLED.name())) {
            throw new ApiException(HttpStatus.CONFLICT, "GENERATION_TASK_NOT_CANCELLABLE", "当前状态无法取消");
        }
        int changed = taskMapper.update(null, new LambdaUpdateWrapper<GenerationTaskEntity>()
                .eq(GenerationTaskEntity::getId, task.getId())
                .eq(GenerationTaskEntity::getUserId, userId)
                .eq(GenerationTaskEntity::getStatus, task.getStatus())
                .set(GenerationTaskEntity::getStatus, GenerationTaskStatus.CANCELLED.name())
                .set(GenerationTaskEntity::getFinishedAt, LocalDateTime.now())
                .set(GenerationTaskEntity::getUpdatedAt, LocalDateTime.now())
                .set(GenerationTaskEntity::getLeaseOwner, null)
                .set(GenerationTaskEntity::getLeaseUntil, null)
                .set(GenerationTaskEntity::getErrorCode, null)
                .set(GenerationTaskEntity::getErrorMessage, null));
        if (changed != 1) {
            throw new ApiException(HttpStatus.CONFLICT, "GENERATION_TASK_NOT_CANCELLABLE", "任务状态已变化，无法取消");
        }
        // Only a never-dispatched job is confirmed safe to release. Remote cancellation is best effort.
        if ("QUEUED".equals(task.getStatus()) && task.getProviderTaskId() == null) {
            settlement.release(task);
        }
        return task;
    }

    private void tryCancelProvider(GenerationTaskEntity task) {
        try {
            GenerationProviderEntity provider = catalogService.requireEnabledProvider(task.getProviderId());
            if (provider.getCancelPath() == null || provider.getCancelPath().isBlank()) {
                return;
            }
            GenerationModelEntity model = catalogService.requireModel(task.getModelId());
            MediaProviderAdapter adapter = adapterRegistry.require(provider);
            var result = adapter.cancel(new MediaCancelCommand(provider, model, task, credentialResolver.resolve(provider)));
            if (result.httpStatus() < 200 || result.httpStatus() >= 300) {
                throw new MediaProviderException("GENERATION_PROVIDER_CANCEL_FAILED", "上游取消未确认");
            }
        } catch (RuntimeException ex) {
            log.error("Cancel upstream generation task {} failed ({})", task.getId(), ex.getClass().getSimpleName());
            taskMapper.update(null, new LambdaUpdateWrapper<GenerationTaskEntity>()
                    .eq(GenerationTaskEntity::getId, task.getId())
                    .eq(GenerationTaskEntity::getStatus, "CANCELLED")
                    .set(GenerationTaskEntity::getErrorCode, "GENERATION_PROVIDER_CANCEL_FAILED")
                    .set(GenerationTaskEntity::getErrorMessage, "本站已停止跟踪，上游取消未确认")
                    .set(GenerationTaskEntity::getUpdatedAt, LocalDateTime.now()));
        }
    }

    GenerationTaskEntity requireMine(Long userId, Long id) {
        GenerationTaskEntity task = taskMapper.selectById(id);
        if (task == null || !Objects.equals(task.getUserId(), userId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "GENERATION_TASK_NOT_FOUND", "任务不存在");
        }
        return task;
    }

    private List<GenerationTaskView> toViews(List<GenerationTaskEntity> tasks) {
        if (tasks.isEmpty()) {
            return List.of();
        }
        List<Long> modelIds = tasks.stream().map(GenerationTaskEntity::getModelId).distinct().toList();
        Map<Long, String> modelNames = modelIds.stream().collect(Collectors.toMap(
                id -> id,
                id -> catalogService.requireModel(id).getName()));
        List<Long> taskIds = tasks.stream().map(GenerationTaskEntity::getId).toList();
        Map<Long, List<GenerationAssetView>> assets = assetMapper
                .selectList(new LambdaQueryWrapper<GenerationAssetEntity>().in(GenerationAssetEntity::getTaskId, taskIds))
                .stream()
                .collect(Collectors.groupingBy(GenerationAssetEntity::getTaskId, Collectors.mapping(GenerationAssetView::from, Collectors.toList())));
        return tasks.stream()
                .map(task -> GenerationTaskView.from(task, modelNames.get(task.getModelId()), assets.getOrDefault(task.getId(), List.of())))
                .toList();
    }

    private GenerationTaskView toView(GenerationTaskEntity task) {
        return toView(task, catalogService.requireModel(task.getModelId()).getName(), assetsOf(task));
    }

    private GenerationTaskView toView(GenerationTaskEntity task, String modelName, List<GenerationAssetView> assets) {
        return GenerationTaskView.from(task, modelName, assets);
    }

    private List<GenerationAssetView> assetsOf(GenerationTaskEntity task) {
        return assetMapper
                .selectList(new LambdaQueryWrapper<GenerationAssetEntity>().eq(GenerationAssetEntity::getTaskId, task.getId()))
                .stream()
                .map(GenerationAssetView::from)
                .toList();
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String clip(String message) {
        if (message == null) {
            return null;
        }
        return message.substring(0, Math.min(message.length(), 500));
    }
}

