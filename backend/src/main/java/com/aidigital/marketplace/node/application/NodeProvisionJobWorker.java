package com.aidigital.marketplace.node.application;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aidigital.marketplace.node.infrastructure.entity.NodeProductPlanEntity;
import com.aidigital.marketplace.node.infrastructure.entity.NodeProvisionJobEntity;
import com.aidigital.marketplace.node.infrastructure.entity.NodeSubscriptionEntity;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeProvisionJobMapper;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeSubscriptionMapper;
import com.aidigital.marketplace.identity.infrastructure.entity.UserEntity;
import com.aidigital.marketplace.identity.infrastructure.mapper.UserMapper;
import com.aidigital.marketplace.order.application.OrderService;
import com.aidigital.marketplace.order.infrastructure.entity.OrderEntity;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;

@Service
public class NodeProvisionJobWorker {

    private static final int MAX_ATTEMPTS = 5;

    private final NodeProvisionJobMapper jobMapper;
    private final NodeSubscriptionMapper subscriptionMapper;
    private final OrderService orderService;
    private final UserMapper userMapper;

    public NodeProvisionJobWorker(
            NodeProvisionJobMapper jobMapper,
            NodeSubscriptionMapper subscriptionMapper,
            OrderService orderService,
            UserMapper userMapper) {
        this.jobMapper = jobMapper;
        this.subscriptionMapper = subscriptionMapper;
        this.orderService = orderService;
        this.userMapper = userMapper;
    }

    @Transactional
    public boolean claim(Long jobId) {
        return claim(jobId, "legacy-worker", UUID.randomUUID().toString());
    }

    @Transactional
    public boolean claim(Long jobId, String owner, String token) {
        LocalDateTime now = LocalDateTime.now();
        int changed = jobMapper.update(null, new LambdaUpdateWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, jobId)
                .and(w -> w.in(NodeProvisionJobEntity::getStatus, List.of("PENDING", "RETRY"))
                        .or(x -> x.eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                                .and(y -> y.isNull(NodeProvisionJobEntity::getLeaseUntil)
                                        .or(z -> z.lt(NodeProvisionJobEntity::getLeaseUntil, now)))))
                .set(NodeProvisionJobEntity::getStatus, "RUNNING")
                .set(NodeProvisionJobEntity::getLeaseOwner, owner)
                .set(NodeProvisionJobEntity::getLeaseToken, token)
                .set(NodeProvisionJobEntity::getLeaseUntil, now.plusMinutes(10))
                .set(NodeProvisionJobEntity::getUpdatedAt, now));
        return changed == 1;
    }

    @Transactional
    public boolean renewLease(Long jobId, String token) {
        LocalDateTime now = LocalDateTime.now();
        return jobMapper.update(null, new LambdaUpdateWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, jobId)
                .eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                .eq(NodeProvisionJobEntity::getLeaseToken, token)
                .gt(NodeProvisionJobEntity::getLeaseUntil, now)
                .set(NodeProvisionJobEntity::getLeaseUntil, now.plusMinutes(10))
                .set(NodeProvisionJobEntity::getUpdatedAt, now)) == 1;
    }

    @Transactional
    public boolean saveTargetExpiry(Long jobId, String token, LocalDateTime expiresAt) {
        int changed = jobMapper.update(null, new LambdaUpdateWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, jobId)
                .eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                .eq(NodeProvisionJobEntity::getLeaseToken, token)
                .gt(NodeProvisionJobEntity::getLeaseUntil, LocalDateTime.now())
                .set(NodeProvisionJobEntity::getTargetExpiresAt, expiresAt)
                .set(NodeProvisionJobEntity::getUpdatedAt, LocalDateTime.now()));
        return changed == 1 && renewLease(jobId, token);
    }

    @Transactional
    public boolean saveRemoteClient(Long jobId, String token, TwoSUiClientAdapter.RemoteClient remote) {
        LocalDateTime now = LocalDateTime.now();
        return jobMapper.update(null, new LambdaUpdateWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, jobId)
                .eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                .eq(NodeProvisionJobEntity::getLeaseToken, token)
                .gt(NodeProvisionJobEntity::getLeaseUntil, now)
                .set(NodeProvisionJobEntity::getRemoteClientId, remote.id())
                .set(NodeProvisionJobEntity::getRemoteClientName, remote.name())
                .set(NodeProvisionJobEntity::getRemoteLinksJson, remote.linksJson())
                .set(NodeProvisionJobEntity::getRemotePrimaryUri, remote.primaryUri())
                .set(NodeProvisionJobEntity::getPublicationStatus, "REMOTE_READY")
                .set(NodeProvisionJobEntity::getUpdatedAt, now)) == 1;
    }

    @Transactional
    public boolean markRemoteClientDisabled(Long jobId, String token) {
        LocalDateTime now = LocalDateTime.now();
        return jobMapper.update(null, new LambdaUpdateWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, jobId)
                .eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                .eq(NodeProvisionJobEntity::getLeaseToken, token)
                .gt(NodeProvisionJobEntity::getLeaseUntil, now)
                .set(NodeProvisionJobEntity::getPublicationStatus, "REMOTE_DISABLED")
                .set(NodeProvisionJobEntity::getUpdatedAt, now)) == 1;
    }

    @Transactional
    public boolean savePublication(Long jobId, String token, String subscriptionUrl) {
        LocalDateTime now = LocalDateTime.now();
        return jobMapper.update(null, new LambdaUpdateWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, jobId)
                .eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                .eq(NodeProvisionJobEntity::getLeaseToken, token)
                .gt(NodeProvisionJobEntity::getLeaseUntil, now)
                .set(NodeProvisionJobEntity::getSubscriptionUrl, subscriptionUrl)
                .set(NodeProvisionJobEntity::getPublicationStatus, "PUBLISHED")
                .set(NodeProvisionJobEntity::getUpdatedAt, now)) == 1;
    }

    @Transactional
    public Long ensurePublicationVersion(Long jobId, Long userId, String token, Long minimumVersion) {
        LocalDateTime now = LocalDateTime.now();
        long minimum = minimumVersion == null ? 0L : minimumVersion;
        NodeProvisionJobEntity job = jobMapper.selectOne(new LambdaQueryWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, jobId)
                .eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                .eq(NodeProvisionJobEntity::getLeaseToken, token)
                .gt(NodeProvisionJobEntity::getLeaseUntil, now)
                .last("FOR UPDATE"));
        if (job == null) {
            return null;
        }
        if (job.getPublicationVersion() != null && job.getPublicationVersion() > minimum) {
            return job.getPublicationVersion();
        }
        jobMapper.incrementPublicationVersion(userId, minimum);
        long version = jobMapper.getIncrementedPublicationVersion();
        LambdaUpdateWrapper<NodeProvisionJobEntity> update = new LambdaUpdateWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, jobId)
                .eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                .eq(NodeProvisionJobEntity::getLeaseToken, token)
                .gt(NodeProvisionJobEntity::getLeaseUntil, LocalDateTime.now());
        if (job.getPublicationVersion() == null) {
            update.isNull(NodeProvisionJobEntity::getPublicationVersion);
        } else {
            update.eq(NodeProvisionJobEntity::getPublicationVersion, job.getPublicationVersion());
        }
        int changed = jobMapper.update(null, update
                .set(NodeProvisionJobEntity::getPublicationVersion, version)
                .set(NodeProvisionJobEntity::getUpdatedAt, LocalDateTime.now()));
        return changed == 1 ? version : null;
    }

    @Transactional
    public Long advancePublicationVersion(Long jobId, Long userId, String token, Long minimumVersion) {
        LocalDateTime now = LocalDateTime.now();
        NodeProvisionJobEntity job = jobMapper.selectOne(new LambdaQueryWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, jobId)
                .eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                .eq(NodeProvisionJobEntity::getLeaseToken, token)
                .gt(NodeProvisionJobEntity::getLeaseUntil, now)
                .last("FOR UPDATE"));
        if (job == null) {
            return null;
        }
        jobMapper.incrementPublicationVersion(userId, minimumVersion == null ? 0L : minimumVersion);
        long version = jobMapper.getIncrementedPublicationVersion();
        int changed = jobMapper.update(null, new LambdaUpdateWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, jobId)
                .eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                .eq(NodeProvisionJobEntity::getLeaseToken, token)
                .gt(NodeProvisionJobEntity::getLeaseUntil, LocalDateTime.now())
                .set(NodeProvisionJobEntity::getPublicationVersion, version)
                .set(NodeProvisionJobEntity::getUpdatedAt, LocalDateTime.now()));
        return changed == 1 ? version : null;
    }

    @Transactional
    public void persistProvision(
            Long jobId,
            String leaseToken,
            Long userId,
            Long productId,
            Long orderId,
            String clientName,
            TwoSUiClientAdapter.RemoteClient remote,
            NodeProductPlanEntity plan,
            LocalDateTime expiresAt) {
        LocalDateTime now = LocalDateTime.now();
        NodeProvisionJobEntity lease = jobMapper.selectOne(new LambdaQueryWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, jobId)
                .eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                .eq(NodeProvisionJobEntity::getLeaseToken, leaseToken)
                .gt(NodeProvisionJobEntity::getLeaseUntil, now)
                .last("FOR UPDATE"));
        if (lease == null) {
            throw new IllegalStateException("node provision lease is stale");
        }
        UserEntity user = userMapper.selectOne(new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getId, userId)
                .last("FOR UPDATE"));
        if (user == null || !"ENABLED".equals(user.getStatus())) {
            throw new IllegalStateException("user is disabled before node entitlement persistence");
        }
        NodeSubscriptionEntity existing = subscriptionMapper.selectOne(new LambdaQueryWrapper<NodeSubscriptionEntity>()
                .eq(NodeSubscriptionEntity::getUserId, userId)
                .eq(NodeSubscriptionEntity::getProductId, productId));
        NodeSubscriptionEntity target = existing == null ? new NodeSubscriptionEntity() : existing;
        target.setUserId(userId);
        target.setProductId(productId);
        target.setLastOrderId(orderId);
        target.setClientName(clientName);
        target.setProviderClientId(remote.id());
        target.setTrafficBytes(plan.getTrafficBytes());
        target.setDeviceLimit(plan.getDeviceLimit());
        target.setRegion(plan.getRegion());
        target.setExpiresAt(expiresAt);
        target.setApiBaseUrl(plan.getApiBaseUrl());
        target.setWebPath(plan.getWebPath());
        target.setInboundIdsJson(plan.getInboundIdsJson());
        target.setSubscriptionUrl(remote.primaryUri());
        target.setClashConfig(remote.linksJson());
        target.setStatus("ACTIVE");
        target.setLastError(null);
        target.setUpdatedAt(now);
        if (existing == null) {
            target.setCreatedAt(now);
            subscriptionMapper.insert(target);
        } else {
            subscriptionMapper.updateById(target);
        }
        int completed = jobMapper.update(null, new LambdaUpdateWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, jobId)
                .eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                .eq(NodeProvisionJobEntity::getLeaseToken, leaseToken)
                .gt(NodeProvisionJobEntity::getLeaseUntil, now)
                .set(NodeProvisionJobEntity::getStatus, "SUCCESS")
                .set(NodeProvisionJobEntity::getLastError, null)
                .set(NodeProvisionJobEntity::getTargetExpiresAt, expiresAt)
                .set(NodeProvisionJobEntity::getEntitlementApplied, true)
                .set(NodeProvisionJobEntity::getLeaseOwner, null)
                .set(NodeProvisionJobEntity::getLeaseToken, null)
                .set(NodeProvisionJobEntity::getLeaseUntil, null)
                .set(NodeProvisionJobEntity::getUpdatedAt, now));
        if (completed != 1) {
            throw new IllegalStateException("node provision lease was replaced before persistence");
        }
        orderService.markDelivered(orderId, "DELIVERED");
    }

    @Transactional
    public void fail(Long jobId, String leaseToken, RuntimeException ex) {
        NodeProvisionJobEntity job = jobMapper.selectOne(new LambdaQueryWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, jobId)
                .eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                .eq(NodeProvisionJobEntity::getLeaseToken, leaseToken)
                .gt(NodeProvisionJobEntity::getLeaseUntil, LocalDateTime.now()));
        if (job == null || "SUCCESS".equals(job.getStatus())) {
            return;
        }
        int attempts = job.getAttempts() == null ? 0 : job.getAttempts();
        attempts++;
        job.setAttempts(attempts);
        job.setStatus(attempts >= MAX_ATTEMPTS ? "FAILED" : "RETRY");
        job.setNextRunAt(LocalDateTime.now().plusSeconds(Math.min(300, attempts * 30L)));
        String message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        job.setLastError(message.substring(0, Math.min(message.length(), 500)));
        int changed = jobMapper.update(null, new LambdaUpdateWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, jobId)
                .eq(NodeProvisionJobEntity::getStatus, "RUNNING")
                .eq(NodeProvisionJobEntity::getLeaseToken, leaseToken)
                .gt(NodeProvisionJobEntity::getLeaseUntil, LocalDateTime.now())
                .set(NodeProvisionJobEntity::getAttempts, attempts)
                .set(NodeProvisionJobEntity::getStatus, job.getStatus())
                .set(NodeProvisionJobEntity::getNextRunAt, job.getNextRunAt())
                .set(NodeProvisionJobEntity::getLastError, job.getLastError())
                .set(NodeProvisionJobEntity::getLeaseOwner, null)
                .set(NodeProvisionJobEntity::getLeaseToken, null)
                .set(NodeProvisionJobEntity::getLeaseUntil, null)
                .set(NodeProvisionJobEntity::getUpdatedAt, LocalDateTime.now()));
        if (changed == 1 && attempts >= MAX_ATTEMPTS) {
            OrderEntity order = orderService.require(job.getOrderId());
            orderService.markDelivered(order.getId(), "FAILED");
        }
    }

    @Transactional
    public void markExpired(Long subscriptionId) {
        subscriptionMapper.update(null, new LambdaUpdateWrapper<NodeSubscriptionEntity>()
                .eq(NodeSubscriptionEntity::getId, subscriptionId)
                .eq(NodeSubscriptionEntity::getStatus, "ACTIVE")
                .set(NodeSubscriptionEntity::getStatus, "EXPIRED")
                .set(NodeSubscriptionEntity::getLastError, null)
                .set(NodeSubscriptionEntity::getUpdatedAt, LocalDateTime.now()));
    }

    @Transactional
    public void recordExpireFailure(Long subscriptionId, String message) {
        String clipped = message == null ? "expire failed" : message.substring(0, Math.min(message.length(), 500));
        subscriptionMapper.update(null, new LambdaUpdateWrapper<NodeSubscriptionEntity>()
                .eq(NodeSubscriptionEntity::getId, subscriptionId)
                .set(NodeSubscriptionEntity::getLastError, clipped)
                .set(NodeSubscriptionEntity::getUpdatedAt, LocalDateTime.now()));
    }
}
