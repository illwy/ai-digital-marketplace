package com.aidigital.marketplace.node.application;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aidigital.marketplace.node.api.dto.NodeProvisionJobView;
import com.aidigital.marketplace.node.api.dto.NodeSubscriptionAdminView;
import com.aidigital.marketplace.node.api.dto.NodeSubscriptionView;
import com.aidigital.marketplace.identity.application.UserQueryService;
import com.aidigital.marketplace.node.infrastructure.entity.NodeProductPlanEntity;
import com.aidigital.marketplace.node.infrastructure.entity.NodeProvisionJobEntity;
import com.aidigital.marketplace.node.infrastructure.entity.NodeSubscriptionEntity;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeProvisionJobMapper;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeSubscriptionMapper;
import com.aidigital.marketplace.order.infrastructure.entity.OrderEntity;
import com.aidigital.marketplace.order.infrastructure.entity.OrderItemEntity;
import com.aidigital.marketplace.order.infrastructure.mapper.OrderItemMapper;
import com.aidigital.marketplace.order.application.OrderService;
import com.aidigital.marketplace.shared.web.ApiException;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;

/**
 * Delivers node products asynchronously. Payment callbacks only enqueue a
 * unique job. Slow 2S-UI HTTP runs outside the job persistence transaction.
 */
@Service
public class NodeProvisioningService {

    private static final Logger log = LoggerFactory.getLogger(NodeProvisioningService.class);
    private static final String ACTION_PROVISION = "PROVISION";

    private final NodeSubscriptionMapper subscriptionMapper;
    private final NodeProvisionJobMapper jobMapper;
    private final OrderItemMapper orderItemMapper;
    private final OrderService orderService;
    private final TwoSUiClientAdapter adapter;
    private final NodeProvisionJobWorker worker;
    private final UserQueryService userQueryService;
    private final SubscriptionGatewayClient subscriptionGatewayClient;
    private final SubscriptionLifecycleGateway subscriptionLifecycleGateway;
    private final String workerId = System.getenv().getOrDefault("HOSTNAME", "marketplace-node-worker");

    public NodeProvisioningService(
            NodeSubscriptionMapper subscriptionMapper,
            NodeProvisionJobMapper jobMapper,
            OrderItemMapper orderItemMapper,
            OrderService orderService,
            TwoSUiClientAdapter adapter,
            NodeProvisionJobWorker worker,
            UserQueryService userQueryService,
            SubscriptionGatewayClient subscriptionGatewayClient,
            SubscriptionLifecycleGateway subscriptionLifecycleGateway) {
        this.subscriptionMapper = subscriptionMapper;
        this.jobMapper = jobMapper;
        this.orderItemMapper = orderItemMapper;
        this.orderService = orderService;
        this.adapter = adapter;
        this.worker = worker;
        this.userQueryService = userQueryService;
        this.subscriptionGatewayClient = subscriptionGatewayClient;
        this.subscriptionLifecycleGateway = subscriptionLifecycleGateway;
    }

    @Transactional
    public void enqueuePaidOrder(OrderEntity order) {
        OrderItemEntity item = requireItem(order.getId());
        NodeProvisionJobEntity existing = jobMapper.selectOne(new LambdaQueryWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getOrderId, order.getId())
                .eq(NodeProvisionJobEntity::getAction, ACTION_PROVISION));
        if (existing != null) {
            return;
        }
        NodeProvisionJobEntity job = new NodeProvisionJobEntity();
        job.setOrderId(order.getId());
        job.setUserId(order.getUserId());
        job.setProductId(item.getProductId());
        job.setAction(ACTION_PROVISION);
        job.setStatus("PENDING");
        job.setAttempts(0);
        job.setNextRunAt(LocalDateTime.now());
        job.setEntitlementApplied(false);
        job.setCreatedAt(LocalDateTime.now());
        job.setUpdatedAt(LocalDateTime.now());
        try {
            jobMapper.insert(job);
        } catch (DuplicateKeyException ignored) {
            // A repeated payment notification raced with the first callback.
        }
    }

    public List<NodeSubscriptionView> listMine(Long userId) {
        List<NodeSubscriptionEntity> entities = subscriptionMapper.selectList(
                new LambdaQueryWrapper<NodeSubscriptionEntity>()
                        .eq(NodeSubscriptionEntity::getUserId, userId)
                        .orderByDesc(NodeSubscriptionEntity::getId));
        return toViews(entities);
    }

    public List<NodeSubscriptionAdminView> listAll(String username, String status) {
        String normalized = username == null ? "" : username.trim();
        List<NodeSubscriptionEntity> entities = subscriptionMapper.selectList(
                new LambdaQueryWrapper<NodeSubscriptionEntity>()
                        .eq(status != null && !status.isBlank(), NodeSubscriptionEntity::getStatus, status)
                        .orderByDesc(NodeSubscriptionEntity::getId)
                        .last("LIMIT 500"));
        Map<Long, String> usernames = userQueryService.findUsernames(
                entities.stream().map(NodeSubscriptionEntity::getUserId).toList());
        return entities.stream()
                .map(entity -> NodeSubscriptionAdminView.from(entity, usernames.get(entity.getUserId())))
                .filter(view -> normalized.isEmpty()
                        || (view.username() != null && view.username().equalsIgnoreCase(normalized))
                        || (view.userId() != null && Long.toString(view.userId()).equals(normalized)))
                .toList();
    }

    public NodeSubscriptionView getMine(Long userId, Long id) {
        NodeSubscriptionEntity entity = subscriptionMapper.selectById(id);
        if (entity == null || !entity.getUserId().equals(userId)) {
            throw new ApiException(org.springframework.http.HttpStatus.NOT_FOUND,
                    "NODE_SUBSCRIPTION_NOT_FOUND", "节点订阅不存在");
        }
        return toViews(List.of(entity)).get(0);
    }

    @Transactional
    public com.aidigital.marketplace.order.api.dto.OrderView createRenewalOrder(Long userId, Long subscriptionId) {
        NodeSubscriptionEntity entity = subscriptionMapper.selectById(subscriptionId);
        if (entity == null || !entity.getUserId().equals(userId)) {
            throw new ApiException(org.springframework.http.HttpStatus.NOT_FOUND,
                    "NODE_SUBSCRIPTION_NOT_FOUND", "节点订阅不存在");
        }
        return orderService.createRenewal(userId, entity.getProductId());
    }

    public List<NodeProvisionJobView> listJobs(String status) {
        return jobMapper.selectList(new LambdaQueryWrapper<NodeProvisionJobEntity>()
                        .eq(status != null && !status.isBlank(), NodeProvisionJobEntity::getStatus, status)
                        .orderByDesc(NodeProvisionJobEntity::getId)
                        .last("LIMIT 100"))
                .stream().map(NodeProvisionJobView::from).toList();
    }

    @Transactional
    public NodeProvisionJobView retryJob(Long id) {
        NodeProvisionJobEntity job = jobMapper.selectById(id);
        if (job == null) {
            throw new ApiException(org.springframework.http.HttpStatus.NOT_FOUND,
                    "NODE_JOB_NOT_FOUND", "开通任务不存在");
        }
        if ("SUCCESS".equals(job.getStatus())) {
            return NodeProvisionJobView.from(job);
        }
        LocalDateTime now = LocalDateTime.now();
        if ("RUNNING".equals(job.getStatus()) && job.getLeaseUntil() != null && job.getLeaseUntil().isAfter(now)) {
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "NODE_JOB_IN_PROGRESS", "开通任务仍在运行");
        }
        job.setStatus("RETRY");
        job.setNextRunAt(now);
        job.setLeaseOwner(null);
        job.setLeaseToken(null);
        job.setLeaseUntil(null);
        job.setUpdatedAt(now);
        int changed = jobMapper.update(null, new LambdaUpdateWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, id)
                .and(w -> w.in(NodeProvisionJobEntity::getStatus, List.of("PENDING", "RETRY", "FAILED"))
                        .or(x -> x.eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                                .and(y -> y.isNull(NodeProvisionJobEntity::getLeaseUntil)
                                        .or(z -> z.le(NodeProvisionJobEntity::getLeaseUntil, now)))))
                .set(NodeProvisionJobEntity::getStatus, "RETRY")
                .set(NodeProvisionJobEntity::getNextRunAt, now)
                .set(NodeProvisionJobEntity::getLeaseOwner, null)
                .set(NodeProvisionJobEntity::getLeaseToken, null)
                .set(NodeProvisionJobEntity::getLeaseUntil, null)
                .set(NodeProvisionJobEntity::getUpdatedAt, now));
        if (changed != 1) {
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "NODE_JOB_CLAIMED", "开通任务已被其他 worker 占用");
        }
        job = jobMapper.selectById(id);
        return NodeProvisionJobView.from(job);
    }

    @Scheduled(fixedDelay = 15000)
    public void processPendingJobs() {
        List<NodeProvisionJobEntity> jobs = jobMapper.selectList(new LambdaQueryWrapper<NodeProvisionJobEntity>()
                .and(w -> w.in(NodeProvisionJobEntity::getStatus, List.of("PENDING", "RETRY"))
                        .le(NodeProvisionJobEntity::getNextRunAt, LocalDateTime.now())
                        .or(x -> x.eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                                .and(y -> y.isNull(NodeProvisionJobEntity::getLeaseUntil)
                                        .or(z -> z.lt(NodeProvisionJobEntity::getLeaseUntil, LocalDateTime.now())))))
                .orderByAsc(NodeProvisionJobEntity::getId)
                .last("LIMIT 10"));
        for (NodeProvisionJobEntity listed : jobs) {
            String leaseToken = UUID.randomUUID().toString();
            if (!worker.claim(listed.getId(), workerId, leaseToken)) {
                continue;
            }
            try {
                provisionRemoteThenPersist(listed.getId(), leaseToken);
            } catch (RuntimeException ex) {
                worker.fail(listed.getId(), leaseToken, ex);
                log.warn("Node provisioning job {} failed", listed.getId());
            }
        }
    }

    @Scheduled(fixedDelay = 60000)
    public void expireSubscriptions() {
        List<NodeSubscriptionEntity> expired = subscriptionMapper.selectList(new LambdaQueryWrapper<NodeSubscriptionEntity>()
                .eq(NodeSubscriptionEntity::getStatus, "ACTIVE")
                .lt(NodeSubscriptionEntity::getExpiresAt, LocalDateTime.now())
                .last("LIMIT 20"));
        for (NodeSubscriptionEntity subscription : expired) {
            try {
                NodeProductPlanEntity plan = NodePlanSnapshot.requireControlPlane(subscription);
                adapter.disable(plan, subscription);
                worker.markExpired(subscription.getId());
            } catch (RuntimeException ex) {
                log.error("Expire node subscription {} failed; refusing current-plan fallback", subscription.getId(), ex);
                worker.recordExpireFailure(subscription.getId(),
                        ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
            }
        }
    }

    private void provisionRemoteThenPersist(Long jobId, String leaseToken) {
        NodeProvisionJobEntity job = jobMapper.selectById(jobId);
        OrderItemEntity item = requireItem(job.getOrderId());
        NodeProductPlanEntity plan = NodePlanSnapshot.requireFromOrderItem(job.getProductId(), item);
        NodeSubscriptionEntity existing = subscriptionMapper.selectOne(new LambdaQueryWrapper<NodeSubscriptionEntity>()
                .eq(NodeSubscriptionEntity::getUserId, job.getUserId())
                .eq(NodeSubscriptionEntity::getProductId, job.getProductId()));
        String username;
        try {
            username = userQueryService.loadEnabled(job.getUserId()).getUsername();
        } catch (RuntimeException disabled) {
            if (job.getRemoteClientId() != null) {
                TwoSUiClientAdapter.RemoteClient checkpoint = new TwoSUiClientAdapter.RemoteClient(
                        job.getRemoteClientId(), job.getRemoteClientName(), job.getRemoteLinksJson(), job.getRemotePrimaryUri());
                disableRemote(plan, existing, checkpoint);
                worker.markRemoteClientDisabled(job.getId(), leaseToken);
            }
            throw disabled;
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt = resolveTargetExpiry(job, existing, now, plan.getDurationDays());
        if (!worker.saveTargetExpiry(job.getId(), leaseToken, expiresAt)) {
            throw new IllegalStateException("node provision lease lost before remote call");
        }
        AtomicBoolean leaseLost = new AtomicBoolean(false);
        ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "node-provision-lease-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
        ScheduledFuture<?> heartbeatTask = heartbeat.scheduleAtFixedRate(() -> {
            if (!worker.renewLease(job.getId(), leaseToken)) {
                leaseLost.set(true);
            }
        }, 2, 2, TimeUnit.MINUTES);
        String clientName = existing == null || existing.getClientName() == null
                ? "market-u" + job.getUserId() + "-p" + job.getProductId()
                : existing.getClientName();
        try {
            TwoSUiClientAdapter.RemoteClient remote;
            if (job.getRemoteClientId() != null && !"REMOTE_DISABLED".equals(job.getPublicationStatus())) {
                remote = new TwoSUiClientAdapter.RemoteClient(
                        job.getRemoteClientId(), job.getRemoteClientName(), job.getRemoteLinksJson(), job.getRemotePrimaryUri());
            } else {
                remote = adapter.provision(
                        plan, existing, clientName, plan.getTrafficBytes(),
                        expiresAt.atZone(java.time.ZoneId.systemDefault()).toEpochSecond(), plan.getDeviceLimit());
                if (!worker.saveRemoteClient(job.getId(), leaseToken, remote)) {
                    throw new IllegalStateException("node provision lease lost after remote persistence");
                }
                try {
                    userQueryService.loadEnabled(job.getUserId());
                } catch (RuntimeException disabled) {
                    disableRemote(plan, existing, remote);
                    worker.markRemoteClientDisabled(job.getId(), leaseToken);
                    throw disabled;
                }
            }
            if (leaseLost.get() || !worker.renewLease(job.getId(), leaseToken)) {
                throw new IllegalStateException("node provision lease lost after remote call");
            }
            String subscriptionUrl = job.getSubscriptionUrl();
            if (subscriptionUrl == null || subscriptionUrl.isBlank()) {
                long currentVersion = subscriptionGatewayClient.currentVersion(job.getUserId());
                Long publicationVersion = worker.ensurePublicationVersion(
                        job.getId(), job.getUserId(), leaseToken, currentVersion);
                if (publicationVersion == null) {
                    throw new IllegalStateException("node provision lease lost before subscription publish");
                }
                boolean published = false;
                for (int versionAttempt = 0; versionAttempt < 4 && !published; versionAttempt++) {
                    List<SubscriptionGatewayClient.SubscriptionResource> resources =
                            collectSubscriptionResources(job, remote, expiresAt);
                    LocalDateTime userExpiresAt = resources.stream()
                            .map(SubscriptionGatewayClient.SubscriptionResource::expiresAt)
                            .filter(java.util.Objects::nonNull)
                            .max(Comparator.naturalOrder())
                            .orElse(expiresAt);
                    try {
                        subscriptionUrl = subscriptionGatewayClient.publish(
                                job.getUserId(), username, resources, userExpiresAt, publicationVersion);
                        published = true;
                    } catch (SubscriptionGatewayClient.StaleSubscriptionVersionException stale) {
                        long latestVersion = subscriptionGatewayClient.currentVersion(job.getUserId());
                        Long nextVersion = worker.advancePublicationVersion(
                                job.getId(), job.getUserId(), leaseToken, latestVersion);
                        if (nextVersion == null) {
                            throw new IllegalStateException("node provision lease lost while advancing publication version");
                        }
                        publicationVersion = nextVersion;
                    }
                }
                if (!published) {
                    throw new IllegalStateException("subscription publish exceeded stale-version retries");
                }
                if (!worker.savePublication(job.getId(), leaseToken, subscriptionUrl)) {
                    throw new IllegalStateException("node provision lease lost after subscription persistence");
                }
            }
            if (leaseLost.get() || !worker.renewLease(job.getId(), leaseToken)) {
                throw new IllegalStateException("node provision lease lost after subscription publish");
            }
            remote = new TwoSUiClientAdapter.RemoteClient(remote.id(), remote.name(), remote.linksJson(), subscriptionUrl);
            try {
                worker.persistProvision(
                        job.getId(), leaseToken, job.getUserId(), job.getProductId(), job.getOrderId(),
                        clientName, remote, plan, expiresAt);
            } catch (RuntimeException persistFailure) {
                disableRemote(plan, existing, remote);
                worker.markRemoteClientDisabled(job.getId(), leaseToken);
                revokeUncommittedPublication(job.getId(), job.getUserId(), leaseToken);
                throw persistFailure;
            }
        } finally {
            heartbeatTask.cancel(true);
            heartbeat.shutdownNow();
        }
    }

    private void disableRemote(
            NodeProductPlanEntity plan,
            NodeSubscriptionEntity existing,
            TwoSUiClientAdapter.RemoteClient remote) {
        NodeSubscriptionEntity target = existing == null ? new NodeSubscriptionEntity() : existing;
        target.setProviderClientId(remote.id());
        adapter.disable(plan, target);
    }

    private void revokeUncommittedPublication(Long jobId, Long userId, String leaseToken) {
        long currentVersion = subscriptionGatewayClient.currentVersion(userId);
        Long tombstoneVersion = worker.advancePublicationVersion(jobId, userId, leaseToken, currentVersion);
        if (tombstoneVersion == null || tombstoneVersion <= currentVersion) {
            throw new IllegalStateException("could not allocate a newer subscription tombstone version");
        }
        subscriptionLifecycleGateway.revoke(
                userId, jobId, currentVersion > 0 ? currentVersion : null, tombstoneVersion);
    }

    private List<SubscriptionGatewayClient.SubscriptionResource> collectSubscriptionResources(
            NodeProvisionJobEntity currentJob,
            TwoSUiClientAdapter.RemoteClient currentRemote,
            LocalDateTime currentExpiresAt) {
        Map<Long, SubscriptionGatewayClient.SubscriptionResource> byProduct = new HashMap<>();
        LocalDateTime now = LocalDateTime.now();
        for (NodeSubscriptionEntity subscription : subscriptionMapper.selectList(new LambdaQueryWrapper<NodeSubscriptionEntity>()
                .eq(NodeSubscriptionEntity::getUserId, currentJob.getUserId())
                .eq(NodeSubscriptionEntity::getStatus, "ACTIVE")
                .gt(NodeSubscriptionEntity::getExpiresAt, now))) {
            byProduct.put(subscription.getProductId(), new SubscriptionGatewayClient.SubscriptionResource(
                    Long.toString(subscription.getProductId()), subscription.getClientName(),
                    subscription.getClashConfig(), subscription.getExpiresAt()));
        }
        for (NodeProvisionJobEntity pending : jobMapper.selectList(new LambdaQueryWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getUserId, currentJob.getUserId())
                .in(NodeProvisionJobEntity::getStatus, List.of("PENDING", "RETRY", "RUNNING"))
                .orderByDesc(NodeProvisionJobEntity::getCreatedAt))) {
            if (!List.of("PENDING", "RETRY", "RUNNING").contains(pending.getStatus())
                    || pending.getRemoteClientId() == null || pending.getTargetExpiresAt() == null
                    || pending.getTargetExpiresAt().isBefore(now)) {
                continue;
            }
            byProduct.put(pending.getProductId(), new SubscriptionGatewayClient.SubscriptionResource(
                    Long.toString(pending.getProductId()), pending.getRemoteClientName(),
                    pending.getRemoteLinksJson(), pending.getTargetExpiresAt()));
        }
        byProduct.put(currentJob.getProductId(), new SubscriptionGatewayClient.SubscriptionResource(
                Long.toString(currentJob.getProductId()), currentRemote.name(),
                currentRemote.linksJson(), currentExpiresAt));
        return byProduct.values().stream()
                .sorted(Comparator.comparing(SubscriptionGatewayClient.SubscriptionResource::resourceKey))
                .toList();
    }

    private List<NodeSubscriptionView> toViews(List<NodeSubscriptionEntity> entities) {
        Map<String, TwoSUiClientAdapter.ClientUsageIndex> usageByPlane = new LinkedHashMap<>();
        List<NodeSubscriptionView> views = new ArrayList<>();
        for (NodeSubscriptionEntity entity : entities) {
            TwoSUiClientAdapter.ClientUsage usage = usageOf(entity, usageByPlane);
            if (usage == null) {
                views.add(NodeSubscriptionView.from(entity));
            } else {
                views.add(NodeSubscriptionView.from(entity, usage.uploadBytes(), usage.downloadBytes()));
            }
        }
        return views;
    }

    private TwoSUiClientAdapter.ClientUsage usageOf(
            NodeSubscriptionEntity entity,
            Map<String, TwoSUiClientAdapter.ClientUsageIndex> usageByPlane) {
        if (!NodePlanSnapshot.hasControlPlane(entity)) {
            return null;
        }
        NodeProductPlanEntity plan = NodePlanSnapshot.requireControlPlane(entity);
        String key = plan.getApiBaseUrl() + "|" + plan.getWebPath();
        TwoSUiClientAdapter.ClientUsageIndex index = usageByPlane.computeIfAbsent(key, ignored -> {
            try {
                return adapter.listUsage(plan);
            } catch (RuntimeException ex) {
                log.warn("Failed to load node usage from {}", plan.getApiBaseUrl());
                return TwoSUiClientAdapter.ClientUsageIndex.empty();
            }
        });
        if (index == null) {
            return null;
        }
        return index.find(entity.getProviderClientId(), entity.getClientName());
    }

    private OrderItemEntity requireItem(Long orderId) {
        OrderItemEntity item = orderItemMapper.selectOne(new LambdaQueryWrapper<OrderItemEntity>()
                .eq(OrderItemEntity::getOrderId, orderId));
        if (item == null) {
            throw new ApiException(org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR,
                    "ORDER_ITEM_MISSING", "订单快照缺失");
        }
        return item;
    }

    private LocalDateTime resolveTargetExpiry(
            NodeProvisionJobEntity job, NodeSubscriptionEntity existing, LocalDateTime now, int durationDays) {
        if (job.getTargetExpiresAt() != null) {
            return job.getTargetExpiresAt();
        }
        LocalDateTime base = existing == null || existing.getExpiresAt() == null
                || existing.getExpiresAt().isBefore(now) ? now : existing.getExpiresAt();
        return base.plusDays(durationDays);
    }
}
