package com.aidigital.marketplace.generation.application;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.aidigital.marketplace.generation.config.GenerationProperties;
import com.aidigital.marketplace.generation.domain.GenerationTaskStatus;
import com.aidigital.marketplace.generation.infrastructure.adapter.GenerationHttpUrlGuard;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaAssetDraft;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaProviderAdapter;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaProviderAdapterRegistry;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaProviderException;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaProviderResult;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaQueryCommand;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaSubmitCommand;
import com.aidigital.marketplace.generation.infrastructure.adapter.ProviderCredentialResolver;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationAssetEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationModelEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;
import com.aidigital.marketplace.generation.infrastructure.mapper.GenerationAssetMapper;
import com.aidigital.marketplace.generation.infrastructure.mapper.GenerationTaskMapper;
import com.aidigital.marketplace.shared.storage.PublicUploadStorage;
import com.aidigital.marketplace.shared.web.ApiException;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;

@Service
public class GenerationTaskProcessor {

    private static final Logger log = LoggerFactory.getLogger(GenerationTaskProcessor.class);
    private static final int MAX_ATTEMPTS = 5;

    private final GenerationTaskMapper taskMapper;
    private final GenerationAssetMapper assetMapper;
    private final GenerationCatalogService catalogService;
    private final MediaProviderAdapterRegistry adapterRegistry;
    private final ProviderCredentialResolver credentialResolver;
    private final GenerationHttpUrlGuard urlGuard;
    private final GenerationJsons jsons;
    private final GenerationSettlement settlement;
    private final GenerationProperties properties;
    private final TransactionTemplate tx;

    public GenerationTaskProcessor(
            GenerationTaskMapper taskMapper,
            GenerationAssetMapper assetMapper,
            GenerationCatalogService catalogService,
            MediaProviderAdapterRegistry adapterRegistry,
            ProviderCredentialResolver credentialResolver,
            GenerationHttpUrlGuard urlGuard,
            GenerationJsons jsons,
            GenerationSettlement settlement,
            GenerationProperties properties,
            PlatformTransactionManager transactionManager) {
        this.taskMapper = taskMapper;
        this.assetMapper = assetMapper;
        this.catalogService = catalogService;
        this.adapterRegistry = adapterRegistry;
        this.credentialResolver = credentialResolver;
        this.urlGuard = urlGuard;
        this.jsons = jsons;
        this.settlement = settlement;
        this.properties = properties;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public void process(Long taskId) {
        GenerationTaskEntity claimed = tx.execute(status -> claim(taskId));
        if (claimed == null) {
            return;
        }
        try {
            dispatch(claimed);
        } catch (MediaProviderException ex) {
            boolean submitting = "DISPATCHING".equals(claimed.getStatus()) && !hasProviderTaskId(claimed.getProviderTaskId());
            boolean transport = isSubmitTransportFailure(ex.getCode());
            boolean unknownSubmit = "GENERATION_SUBMISSION_UNKNOWN".equals(ex.getCode()) || (submitting && transport);
            boolean preflightReject = submitting && !unknownSubmit;
            tx.executeWithoutResult(status -> fail(taskId,
                    unknownSubmit ? "GENERATION_SUBMISSION_UNKNOWN" : preflightReject ? ex.getCode() : "GENERATION_PROVIDER_REQUEST_FAILED",
                    unknownSubmit ? "上游提交结果未知，请联系管理员核对，勿重复提交"
                            : preflightReject ? ex.getMessage() : "上游查询失败，等待重试",
                    unknownSubmit || preflightReject, claimed.getLeaseOwner(), !unknownSubmit));
        } catch (RuntimeException ex) {
            log.error("Generation task {} failed ({})", taskId, ex.getClass().getSimpleName());
            boolean unknownSubmit = "DISPATCHING".equals(claimed.getStatus()) && !hasProviderTaskId(claimed.getProviderTaskId());
            tx.executeWithoutResult(status -> fail(
                    taskId,
                    unknownSubmit ? "GENERATION_SUBMISSION_UNKNOWN" : "GENERATION_WORKER_FAILED",
                    unknownSubmit ? "上游提交结果未知，请联系管理员核对，勿重复提交" : "任务处理失败，请稍后查询",
                    unknownSubmit,
                    claimed.getLeaseOwner(),
                    !unknownSubmit));
        }
    }

    @Transactional
    public GenerationTaskEntity claim(Long taskId) {
        GenerationTaskEntity task = taskMapper.selectById(taskId);
        if (task == null || GenerationTaskStatus.isTerminal(task.getStatus())) {
            return null;
        }
        LocalDateTime now = LocalDateTime.now();
        if (task.getNextRunAt() != null && task.getNextRunAt().isAfter(now)) {
            return null;
        }
        LocalDateTime leaseUntil = now.plusSeconds(Math.max(10, properties.getLeaseTimeoutSeconds()));
        String leaseOwner = UUID.randomUUID().toString();
        if ("QUEUED".equals(task.getStatus())) {
            int changed = taskMapper.update(null, new LambdaUpdateWrapper<GenerationTaskEntity>()
                    .eq(GenerationTaskEntity::getId, taskId)
                    .eq(GenerationTaskEntity::getStatus, "QUEUED")
                    .and(w -> w.isNull(GenerationTaskEntity::getNextRunAt).or().le(GenerationTaskEntity::getNextRunAt, now))
                    .set(GenerationTaskEntity::getStatus, "DISPATCHING")
                    .set(GenerationTaskEntity::getLeaseOwner, leaseOwner)
                    .set(GenerationTaskEntity::getLeaseUntil, leaseUntil)
                    .set(GenerationTaskEntity::getStartedAt, now)
                    .set(GenerationTaskEntity::getUpdatedAt, now)
                    .setSql("attempts = attempts + 1"));
            return changed == 1 ? taskMapper.selectById(taskId) : null;
        }
        if (("RUNNING".equals(task.getStatus()) || "DISPATCHING".equals(task.getStatus()))
                && (task.getLeaseUntil() == null || !task.getLeaseUntil().isAfter(now))) {
            if (!hasProviderTaskId(task.getProviderTaskId())) {
                taskMapper.update(null, new LambdaUpdateWrapper<GenerationTaskEntity>()
                        .eq(GenerationTaskEntity::getId, taskId)
                        .eq(GenerationTaskEntity::getStatus, task.getStatus())
                        .and(w -> w.isNull(GenerationTaskEntity::getProviderTaskId).or().eq(GenerationTaskEntity::getProviderTaskId, ""))
                        .and(w -> w.isNull(GenerationTaskEntity::getLeaseUntil).or().le(GenerationTaskEntity::getLeaseUntil, now))
                        .set(GenerationTaskEntity::getStatus, "FAILED")
                        .set(GenerationTaskEntity::getErrorCode, "GENERATION_SUBMISSION_UNKNOWN")
                        .set(GenerationTaskEntity::getErrorMessage, "上游提交结果未知，未自动重复提交")
                        .set(GenerationTaskEntity::getFinishedAt, now)
                        .set(GenerationTaskEntity::getLeaseOwner, null)
                        .set(GenerationTaskEntity::getLeaseUntil, null)
                        .set(GenerationTaskEntity::getUpdatedAt, now));
                return null;
            }
            int changed = taskMapper.update(null, new LambdaUpdateWrapper<GenerationTaskEntity>()
                    .eq(GenerationTaskEntity::getId, taskId)
                    .in(GenerationTaskEntity::getStatus, List.of("RUNNING", "DISPATCHING"))
                    .and(w -> w.isNull(GenerationTaskEntity::getNextRunAt).or().le(GenerationTaskEntity::getNextRunAt, now))
                    .and(w -> w.isNull(GenerationTaskEntity::getLeaseUntil).or().le(GenerationTaskEntity::getLeaseUntil, now))
                    .set(GenerationTaskEntity::getLeaseOwner, leaseOwner)
                    .set(GenerationTaskEntity::getLeaseUntil, leaseUntil)
                    .set(GenerationTaskEntity::getUpdatedAt, now)
                    .setSql("attempts = attempts + 1"));
            return changed == 1 ? taskMapper.selectById(taskId) : null;
        }
        return null;
    }

    private void dispatch(GenerationTaskEntity task) {
        ProviderCall call = callProvider(task);
        tx.executeWithoutResult(status -> applyResult(task.getId(), call.provider(), call.result(), task.getLeaseOwner()));
    }

    private ProviderCall callProvider(GenerationTaskEntity task) {
        try {
            GenerationProviderEntity provider = catalogService.requireEnabledProvider(task.getProviderId());
            GenerationModelEntity model = catalogService.requireModel(task.getModelId());
            MediaProviderAdapter adapter = adapterRegistry.require(provider);
            String credential = credentialResolver.resolve(provider);
            MediaProviderResult result;
            if (task.getProviderTaskId() == null || task.getProviderTaskId().isBlank()) {
                if (!"DISPATCHING".equals(task.getStatus())) {
                    throw new MediaProviderException("GENERATION_SUBMISSION_UNKNOWN", "缺少上游任务 ID，禁止重新提交");
                }
                result = adapter.submit(new MediaSubmitCommand(provider, model, task, credential));
            } else {
                result = adapter.query(new MediaQueryCommand(provider, model, task, credential));
            }
            return new ProviderCall(provider, result);
        } catch (ApiException ex) {
            // URL guard, credential resolution, and config checks throw before any bytes are sent.
            throw new MediaProviderException(ex.getCode(), ex.getMessage());
        }
    }

    @Transactional
    public void applyResult(Long taskId, GenerationProviderEntity provider, MediaProviderResult result) {
        applyResult(taskId, provider, result, null);
    }

    @Transactional
    public void applyResult(Long taskId, GenerationProviderEntity provider, MediaProviderResult result, String leaseOwner) {
        GenerationTaskEntity task = taskMapper.selectById(taskId);
        if (task == null || GenerationTaskStatus.isTerminal(task.getStatus())) {
            return;
        }
        String extras = result.extras() == null ? null : jsons.writeClipped(result.extras(), properties.getMaxRawJsonChars());
        String mapped = result.mappedStatus();
        boolean async = "ASYNC".equals(provider.getExecutionMode());
        boolean submissionPhase = "DISPATCHING".equals(task.getStatus())
                && (task.getProviderTaskId() == null || task.getProviderTaskId().isBlank());
        if (submissionPhase && isTransientProviderHttp(result.httpStatus())) {
            fail(taskId, "GENERATION_SUBMISSION_UNKNOWN", "上游提交结果未知，未自动重复提交", true, leaseOwner, false);
            return;
        }
        String nextStatus = async && hasProviderTaskId(task.getProviderTaskId()) && isTransientProviderHttp(result.httpStatus())
                ? "RUNNING"
                : decideStatus(mapped, async, result, task.getProviderTaskId());
        if (nextStatus == null) {
            fail(taskId,
                    submissionPhase ? "GENERATION_SUBMISSION_UNKNOWN" : firstNonBlank(result.errorCode(), "GENERATION_PROVIDER_UNMAPPED"),
                    submissionPhase ? "上游提交结果未知，未自动重复提交"
                            : firstNonBlank(result.errorMessage(), "上游响应无法映射到任务状态"),
                    true,
                    leaseOwner,
                    !submissionPhase);
            return;
        }
        String resolvedProviderTaskId = firstNonBlank(result.providerTaskId(), task.getProviderTaskId());
        if ("RUNNING".equals(nextStatus)
                && (resolvedProviderTaskId == null || resolvedProviderTaskId.isBlank())) {
            fail(taskId, "GENERATION_SUBMISSION_UNKNOWN", "异步上游未返回任务 ID，未自动重复提交", true, leaseOwner, false);
            return;
        }
        if (!task.getStatus().equals(nextStatus) && !GenerationTaskStatus.canTransition(task.getStatus(), nextStatus)) {
            if (GenerationTaskStatus.isTerminal(task.getStatus())) {
                return;
            }
            fail(taskId, "GENERATION_STATUS_CONFLICT", "状态流转非法: " + task.getStatus() + " -> " + nextStatus, true, leaseOwner);
            return;
        }
        List<MediaAssetDraft> safeAssets = List.of();
        if ("SUCCEEDED".equals(nextStatus)) {
            safeAssets = safeAssets(task, result.assets());
            if (safeAssets.isEmpty()) {
                fail(taskId, "GENERATION_ASSET_INVALID", "上游未返回可用产物", true, leaseOwner, true);
                return;
            }
        }
        LocalDateTime now = LocalDateTime.now();
        LambdaUpdateWrapper<GenerationTaskEntity> update = new LambdaUpdateWrapper<GenerationTaskEntity>()
                .eq(GenerationTaskEntity::getId, taskId)
                .eq(GenerationTaskEntity::getStatus, task.getStatus())
                .eq(leaseOwner != null, GenerationTaskEntity::getLeaseOwner, leaseOwner)
                .isNull(leaseOwner == null, GenerationTaskEntity::getLeaseOwner)
                .set(GenerationTaskEntity::getProviderTaskId, firstNonBlank(result.providerTaskId(), task.getProviderTaskId()))
                .set(GenerationTaskEntity::getProviderStatus, result.providerStatus())
                .set(GenerationTaskEntity::getExtrasJson, extras)
                .set(GenerationTaskEntity::getLeaseOwner, null)
                .set(GenerationTaskEntity::getLeaseUntil, null)
                .set(GenerationTaskEntity::getUpdatedAt, now);
        if (!task.getStatus().equals(nextStatus)) {
            update.set(GenerationTaskEntity::getStatus, nextStatus);
        }
        if (GenerationTaskStatus.isTerminal(nextStatus)) {
            update.set(GenerationTaskEntity::getFinishedAt, now)
                    .set(GenerationTaskEntity::getErrorCode, "FAILED".equals(nextStatus) ? firstNonBlank(result.errorCode(), "GENERATION_PROVIDER_FAILED") : null)
                    .set(GenerationTaskEntity::getErrorMessage, "FAILED".equals(nextStatus) ? clip(result.errorMessage()) : null);
        } else {
            update.set(GenerationTaskEntity::getNextRunAt, now.plusSeconds(async ? 5 : 0))
                    .set(GenerationTaskEntity::getAttempts, 0)
                    .set(GenerationTaskEntity::getErrorCode, null)
                    .set(GenerationTaskEntity::getErrorMessage, null);
        }
        int changed = taskMapper.update(null, update);
        if (changed != 1) {
            return;
        }
        if ("SUCCEEDED".equals(nextStatus)) {
            persistAssets(task, safeAssets);
            settlement.capture(task);
        } else if ("FAILED".equals(nextStatus) || "CANCELLED".equals(nextStatus)) {
            settlement.release(task);
        }
    }

    private String decideStatus(String mapped, boolean async, MediaProviderResult result, String existingProviderTaskId) {
        if ("FAILED".equals(mapped) || "CANCELLED".equals(mapped) || "SUCCEEDED".equals(mapped)) {
            return mapped;
        }
        if ("RUNNING".equals(mapped) || "QUEUED".equals(mapped) || "DISPATCHING".equals(mapped)) {
            return "RUNNING";
        }
        if (mapped == null) {
            if (result.httpStatus() < 200 || result.httpStatus() >= 300) {
                return "FAILED";
            }
            if (!async && result.assets() != null && !result.assets().isEmpty()) {
                return "SUCCEEDED";
            }
            boolean newProviderTask = result.providerTaskId() != null && !result.providerTaskId().isBlank();
            boolean alreadyKnown = existingProviderTaskId != null && !existingProviderTaskId.isBlank();
            // Submit may ack with only a new id. A later poll that still has no mapped status must not stay RUNNING.
            if (async && newProviderTask && !alreadyKnown) {
                return "RUNNING";
            }
            return null;
        }
        return mapped;
    }

    private List<MediaAssetDraft> safeAssets(GenerationTaskEntity task, List<MediaAssetDraft> drafts) {
        if (drafts == null) {
            return List.of();
        }
        return drafts.stream()
                .filter(draft -> {
                    boolean safe = draft != null && draft.url() != null
                            && (urlGuard.isSafeAssetUrl(draft.url()) || PublicUploadStorage.isPublicUploadUrl(draft.url()));
                    if (!safe) {
                        log.error("Skipping unsafe or empty generation asset url for task {}", task.getId());
                    }
                    return safe;
                })
                .toList();
    }

    private void persistAssets(GenerationTaskEntity task, List<MediaAssetDraft> drafts) {
        LocalDateTime now = LocalDateTime.now();
        for (MediaAssetDraft draft : drafts) {
            GenerationAssetEntity asset = new GenerationAssetEntity();
            asset.setTaskId(task.getId());
            asset.setUserId(task.getUserId());
            asset.setMediaType(task.getMediaType());
            asset.setUrl(draft.url());
            asset.setMimeType(draft.mimeType());
            asset.setWidth(draft.width());
            asset.setHeight(draft.height());
            asset.setDurationMs(draft.durationMs());
            asset.setCreatedAt(now);
            assetMapper.insert(asset);
        }
    }

    @Transactional
    public void fail(Long taskId, String code, String message, boolean terminalNow) {
        fail(taskId, code, message, terminalNow, null, true);
    }

    @Transactional
    void fail(Long taskId, String code, String message, boolean terminalNow, String leaseOwner) {
        fail(taskId, code, message, terminalNow, leaseOwner, true);
    }

    @Transactional
    void fail(Long taskId, String code, String message, boolean terminalNow, String leaseOwner, boolean releaseSettlement) {
        GenerationTaskEntity task = taskMapper.selectById(taskId);
        if (task == null || GenerationTaskStatus.isTerminal(task.getStatus())) {
            return;
        }
        int attempts = task.getAttempts() == null ? 0 : task.getAttempts();
        boolean giveUp = terminalNow || attempts >= MAX_ATTEMPTS;
        String next = giveUp ? "FAILED" : hasProviderTaskId(task.getProviderTaskId()) ? "RUNNING" : "QUEUED";
        LocalDateTime now = LocalDateTime.now();
        LambdaUpdateWrapper<GenerationTaskEntity> update = new LambdaUpdateWrapper<GenerationTaskEntity>()
                .eq(GenerationTaskEntity::getId, taskId)
                .eq(GenerationTaskEntity::getStatus, task.getStatus())
                .isNull(leaseOwner == null, GenerationTaskEntity::getLeaseOwner);
        if (leaseOwner != null) {
            update.eq(GenerationTaskEntity::getLeaseOwner, leaseOwner);
        }
        int changed = taskMapper.update(null, update
                .set(GenerationTaskEntity::getStatus, next)
                .set(GenerationTaskEntity::getErrorCode, code)
                .set(GenerationTaskEntity::getErrorMessage, clip(message))
                .set(GenerationTaskEntity::getLeaseOwner, null)
                .set(GenerationTaskEntity::getLeaseUntil, null)
                .set(GenerationTaskEntity::getNextRunAt, giveUp ? null : now.plusSeconds(Math.min(300, attempts * 15L)))
                .set(GenerationTaskEntity::getFinishedAt, giveUp ? now : null)
                .set(GenerationTaskEntity::getUpdatedAt, now));
        if (giveUp && changed == 1 && releaseSettlement) {
            settlement.release(task);
        }
    }

    public List<GenerationTaskEntity> dueTasks(int limit) {
        LocalDateTime now = LocalDateTime.now();
        return taskMapper.selectList(new LambdaQueryWrapper<GenerationTaskEntity>()
                .and(w -> w
                        .and(q -> q.eq(GenerationTaskEntity::getStatus, "QUEUED")
                                .and(r -> r.isNull(GenerationTaskEntity::getNextRunAt).or().le(GenerationTaskEntity::getNextRunAt, now)))
                        .or(q -> q.in(GenerationTaskEntity::getStatus, List.of("DISPATCHING", "RUNNING"))
                                .and(r -> r.isNull(GenerationTaskEntity::getNextRunAt).or().le(GenerationTaskEntity::getNextRunAt, now))
                                .and(r -> r.isNull(GenerationTaskEntity::getLeaseUntil).or().le(GenerationTaskEntity::getLeaseUntil, now))))
                .orderByAsc(GenerationTaskEntity::getId)
                .last("LIMIT " + Math.max(1, Math.min(limit, 50))));
    }

    private static String firstNonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static boolean hasProviderTaskId(String value) {
        return value != null && !value.isBlank();
    }

    private static boolean isTransientProviderHttp(int status) {
        return status == 408 || status == 425 || status == 429 || status >= 500;
    }

    private static boolean isSubmitTransportFailure(String code) {
        return "GENERATION_PROVIDER_REQUEST_FAILED".equals(code) || "GENERATION_PROVIDER_INTERRUPTED".equals(code);
    }

    private static String clip(String message) {
        if (message == null) {
            return null;
        }
        return message.substring(0, Math.min(message.length(), 500));
    }

    private record ProviderCall(GenerationProviderEntity provider, MediaProviderResult result) {
    }
}
