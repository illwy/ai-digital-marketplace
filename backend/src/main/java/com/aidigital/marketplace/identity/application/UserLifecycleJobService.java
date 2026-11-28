package com.aidigital.marketplace.identity.application;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.aidigital.marketplace.identity.infrastructure.entity.UserEntity;
import com.aidigital.marketplace.identity.infrastructure.entity.UserLifecycleJobEntity;
import com.aidigital.marketplace.identity.infrastructure.mapper.UserLifecycleJobMapper;
import com.aidigital.marketplace.identity.infrastructure.mapper.UserMapper;
import com.aidigital.marketplace.node.application.NodePlanSnapshot;
import com.aidigital.marketplace.node.application.SubscriptionGatewayClient;
import com.aidigital.marketplace.node.application.SubscriptionLifecycleGateway;
import com.aidigital.marketplace.node.application.TwoSUiClientAdapter;
import com.aidigital.marketplace.node.infrastructure.entity.NodeProductPlanEntity;
import com.aidigital.marketplace.node.infrastructure.entity.NodeProvisionJobEntity;
import com.aidigital.marketplace.node.infrastructure.entity.NodeSubscriptionEntity;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeProvisionJobMapper;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeSubscriptionMapper;
import com.aidigital.marketplace.order.infrastructure.entity.OrderItemEntity;
import com.aidigital.marketplace.order.infrastructure.mapper.OrderItemMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

/**
 * Durable account disable and re-enable. One row per user keeps the latest desired
 * status. Remote effects coordinate with node provisioning via per-user leases and
 * re-collect active entitlements under an entitlement revision guard.
 */
@Service
public class UserLifecycleJobService {

    private static final Logger log = LoggerFactory.getLogger(UserLifecycleJobService.class);

    private final UserLifecycleJobMapper jobMapper;
    private final UserLifecycleJobWorker worker;
    private final NodeSubscriptionMapper subscriptionMapper;
    private final UserMapper userMapper;
    private final TwoSUiClientAdapter adapter;
    private final SubscriptionGatewayClient subscriptionGatewayClient;
    private final SubscriptionLifecycleGateway revocationGateway;
    private final NodeProvisionJobMapper provisionJobMapper;
    private final OrderItemMapper orderItemMapper;
    private final String workerId = System.getenv().getOrDefault("HOSTNAME", "marketplace-lifecycle-worker");

    UserLifecycleJobService(
            UserLifecycleJobMapper jobMapper,
            UserLifecycleJobWorker worker,
            NodeSubscriptionMapper subscriptionMapper,
            UserMapper userMapper,
            TwoSUiClientAdapter adapter,
            SubscriptionGatewayClient subscriptionGatewayClient,
            SubscriptionLifecycleGateway revocationGateway) {
        this(jobMapper, worker, subscriptionMapper, userMapper, adapter, subscriptionGatewayClient,
                revocationGateway, null, null);
    }

    @Autowired
    public UserLifecycleJobService(
            UserLifecycleJobMapper jobMapper,
            UserLifecycleJobWorker worker,
            NodeSubscriptionMapper subscriptionMapper,
            UserMapper userMapper,
            TwoSUiClientAdapter adapter,
            SubscriptionGatewayClient subscriptionGatewayClient,
            SubscriptionLifecycleGateway revocationGateway,
            NodeProvisionJobMapper provisionJobMapper,
            OrderItemMapper orderItemMapper) {
        this.jobMapper = jobMapper;
        this.worker = worker;
        this.subscriptionMapper = subscriptionMapper;
        this.userMapper = userMapper;
        this.adapter = adapter;
        this.subscriptionGatewayClient = subscriptionGatewayClient;
        this.revocationGateway = revocationGateway;
        this.provisionJobMapper = provisionJobMapper;
        this.orderItemMapper = orderItemMapper;
    }

    public void enqueue(Long userId, String desiredStatus) {
        worker.enqueue(userId, desiredStatus);
    }

    @Scheduled(fixedDelay = 15000)
    public void processDue() {
        LocalDateTime now = LocalDateTime.now();
        List<UserLifecycleJobEntity> jobs = jobMapper.selectList(new LambdaQueryWrapper<UserLifecycleJobEntity>()
                .and(w -> w.in(UserLifecycleJobEntity::getStatus, List.of("PENDING", "RETRY"))
                        .le(UserLifecycleJobEntity::getNextRunAt, now)
                        .or(x -> x.eq(UserLifecycleJobEntity::getStatus, "RUNNING")
                                .and(y -> y.isNull(UserLifecycleJobEntity::getLeaseUntil)
                                        .or(z -> z.lt(UserLifecycleJobEntity::getLeaseUntil, now)))))
                .orderByAsc(UserLifecycleJobEntity::getId)
                .last("LIMIT 10"));
        for (UserLifecycleJobEntity listed : jobs) {
            String userLeaseToken = UUID.randomUUID().toString();
            if (!worker.acquireUserLease(listed.getUserId(), workerId, userLeaseToken)) {
                continue;
            }
            try {
                String token = UUID.randomUUID().toString();
                long version = listed.getDesiredVersion() == null ? 0L : listed.getDesiredVersion();
                if (!worker.claim(listed.getId(), workerId, token, version)) {
                    continue;
                }
                try {
                    apply(listed.getId(), token, version, userLeaseToken);
                } catch (RuntimeException ex) {
                    worker.fail(listed.getId(), token, version, ex);
                    log.warn("User lifecycle job {} failed", listed.getId());
                }
            } finally {
                worker.releaseUserLease(listed.getUserId(), userLeaseToken);
            }
        }
    }

    public void apply(Long jobId, String token, long desiredVersion) {
        apply(jobId, token, desiredVersion, null);
    }

    public void apply(Long jobId, String token, long desiredVersion, String userLeaseToken) {
        UserLifecycleJobEntity job = jobMapper.selectById(jobId);
        if (job == null
                || !token.equals(job.getLeaseToken())
                || job.getDesiredVersion() == null
                || job.getDesiredVersion() != desiredVersion
                || !"RUNNING".equals(job.getStatus())
                || job.getLeaseUntil() == null
                || !job.getLeaseUntil().isAfter(LocalDateTime.now())) {
            worker.abandonIfSuperseded(jobId, token, desiredVersion);
            return;
        }
        if (!stillCurrent(jobId, job.getUserId(), token, desiredVersion, userLeaseToken)) {
            return;
        }
        if ("DISABLED".equals(job.getDesiredStatus())) {
            disable(job, token, desiredVersion, userLeaseToken);
        } else if ("ENABLED".equals(job.getDesiredStatus())) {
            enable(job, token, desiredVersion, userLeaseToken);
        } else {
            throw new IllegalStateException("unsupported lifecycle status");
        }
    }

    private void disable(UserLifecycleJobEntity job, String token, long desiredVersion, String userLeaseToken) {
        LocalDateTime now = LocalDateTime.now();
        for (NodeSubscriptionEntity subscription : subscriptions(job.getUserId())) {
            if (!live(subscription, now) || !hasRemoteTarget(subscription)) {
                continue;
            }
            if (!stillCurrent(job.getId(), job.getUserId(), token, desiredVersion, userLeaseToken)) {
                return;
            }
            adapter.disable(NodePlanSnapshot.requireControlPlane(subscription), subscription);
        }
        if (provisionJobMapper != null && orderItemMapper != null) {
            for (NodeProvisionJobEntity pending : unfinishedProvisionJobs(job.getUserId())) {
                if (pending.getRemoteClientId() == null
                        && (pending.getRemoteClientName() == null || pending.getRemoteClientName().isBlank())) {
                    continue;
                }
                if (!stillCurrent(job.getId(), job.getUserId(), token, desiredVersion, userLeaseToken)) {
                    return;
                }
                OrderItemEntity item = orderItemMapper.selectOne(new LambdaQueryWrapper<OrderItemEntity>()
                        .eq(OrderItemEntity::getOrderId, pending.getOrderId()));
                if (item == null || item.getNodeApiBaseUrl() == null || item.getNodeApiBaseUrl().isBlank()) {
                    continue;
                }
                NodeProductPlanEntity plan = NodePlanSnapshot.requireFromOrderItem(pending.getProductId(), item);
                NodeSubscriptionEntity target = new NodeSubscriptionEntity();
                target.setProviderClientId(pending.getRemoteClientId());
                target.setClientName(pending.getRemoteClientName());
                adapter.disable(plan, target);
                worker.markProvisionJobRemoteDisabled(pending.getId());
            }
        }
        if (!stillCurrent(job.getId(), job.getUserId(), token, desiredVersion, userLeaseToken)) {
            return;
        }
        if (!revoke(job, token, desiredVersion)) {
            return;
        }
        complete(job.getId(), token, desiredVersion, null);
    }

    private void enable(UserLifecycleJobEntity job, String token, long desiredVersion, String userLeaseToken) {
        if (!stillCurrent(job.getId(), job.getUserId(), token, desiredVersion, userLeaseToken)) {
            return;
        }
        if (!revoke(job, token, desiredVersion)) {
            return;
        }
        publishFreshWithLiveCollection(job, token, desiredVersion, userLeaseToken);
    }

    private void publishFreshWithLiveCollection(
            UserLifecycleJobEntity job,
            String token,
            long desiredVersion,
            String userLeaseToken) {
        UserEntity user = userMapper.selectById(job.getUserId());
        if (user == null || user.getUsername() == null || user.getUsername().isBlank()) {
            throw new IllegalStateException("lifecycle user is missing");
        }
        long minimum = subscriptionGatewayClient.currentVersion(job.getUserId());
        for (int attempt = 0; attempt < 6; attempt++) {
            if (!stillCurrent(job.getId(), job.getUserId(), token, desiredVersion, userLeaseToken)) {
                return;
            }
            long revisionBefore = worker.currentEntitlementRevision(job.getUserId());
            List<SubscriptionGatewayClient.SubscriptionResource> resources = collectLiveResourcesAndReenable(
                    job, token, desiredVersion, userLeaseToken);
            if (resources == null) {
                return;
            }
            long revisionAfter = worker.currentEntitlementRevision(job.getUserId());
            if (revisionAfter != revisionBefore) {
                continue;
            }
            if (resources.isEmpty()) {
                if (worker.finish(job.getId(), token, desiredVersion, null, revisionBefore)) {
                    return;
                }
                continue;
            }
            Long version = worker.allocatePublicationVersion(job.getId(), token, desiredVersion, minimum);
            if (version == null) {
                worker.abandonIfSuperseded(job.getId(), token, desiredVersion);
                return;
            }
            LocalDateTime expiresAt = resources.stream()
                    .map(SubscriptionGatewayClient.SubscriptionResource::expiresAt)
                    .filter(value -> value != null)
                    .max(Comparator.naturalOrder())
                    .orElse(null);
            String url;
            try {
                url = subscriptionGatewayClient.publish(
                        job.getUserId(), user.getUsername(), resources, expiresAt, version);
            } catch (SubscriptionGatewayClient.StaleSubscriptionVersionException stale) {
                minimum = Math.max(minimum, subscriptionGatewayClient.currentVersion(job.getUserId()));
                continue;
            }
            if (worker.finish(job.getId(), token, desiredVersion, url, revisionBefore)) {
                return;
            }
            minimum = Math.max(minimum, version);
        }
        throw new IllegalStateException("subscription enable publish exceeded coordination retries");
    }

    private List<SubscriptionGatewayClient.SubscriptionResource> collectLiveResourcesAndReenable(
            UserLifecycleJobEntity job,
            String token,
            long desiredVersion,
            String userLeaseToken) {
        LocalDateTime now = LocalDateTime.now();
        List<SubscriptionGatewayClient.SubscriptionResource> resources = new ArrayList<>();
        for (NodeSubscriptionEntity subscription : subscriptions(job.getUserId())) {
            if (!live(subscription, now) || !hasRemoteTarget(subscription)) {
                continue;
            }
            if (!stillCurrent(job.getId(), job.getUserId(), token, desiredVersion, userLeaseToken)) {
                return null;
            }
            if (subscription.getClientName() == null || subscription.getClientName().isBlank()) {
                throw new IllegalStateException("node subscription is missing a client name");
            }
            NodeProductPlanEntity plan = NodePlanSnapshot.requireControlPlane(subscription);
            long traffic = subscription.getTrafficBytes() == null ? 0L : subscription.getTrafficBytes();
            int deviceLimit = subscription.getDeviceLimit() == null ? 0 : subscription.getDeviceLimit();
            long expiry = subscription.getExpiresAt().atZone(ZoneId.systemDefault()).toEpochSecond();
            TwoSUiClientAdapter.RemoteClient remote = adapter.provision(
                    plan, subscription, subscription.getClientName(), traffic, expiry, deviceLimit);
            String links = subscription.getClashConfig();
            if (links == null || links.isBlank()) {
                links = remote.linksJson();
            }
            if (links == null || links.isBlank()) {
                throw new IllegalStateException("node subscription has no protocol links");
            }
            resources.add(new SubscriptionGatewayClient.SubscriptionResource(
                    Long.toString(subscription.getProductId()),
                    subscription.getClientName(),
                    links,
                    subscription.getExpiresAt()));
        }
        resources.sort(Comparator.comparing(SubscriptionGatewayClient.SubscriptionResource::resourceKey));
        return resources;
    }

    private boolean revoke(UserLifecycleJobEntity job, String token, long desiredVersion) {
        long remote = subscriptionGatewayClient.currentVersion(job.getUserId());
        Long match = remote > 0 ? remote : null;
        for (int attempt = 0; attempt < 4; attempt++) {
            Long publicationVersion = worker.allocatePublicationVersion(
                    job.getId(), token, desiredVersion, remote);
            if (publicationVersion == null) {
                worker.abandonIfSuperseded(job.getId(), token, desiredVersion);
                return false;
            }
            try {
                revocationGateway.revoke(job.getUserId(), desiredVersion, match, publicationVersion);
                return true;
            } catch (SubscriptionGatewayClient.StaleSubscriptionVersionException stale) {
                long latest = subscriptionGatewayClient.currentVersion(job.getUserId());
                match = latest > 0 ? latest : null;
                remote = latest;
            }
        }
        throw new IllegalStateException("subscription revoke exceeded stale-version retries");
    }

    private void complete(Long jobId, String token, long desiredVersion, String subscriptionUrl) {
        if (!worker.finish(jobId, token, desiredVersion, subscriptionUrl)) {
            worker.abandonIfSuperseded(jobId, token, desiredVersion);
        }
    }

    private boolean stillCurrent(
            Long jobId, Long userId, String token, long desiredVersion, String userLeaseToken) {
        boolean jobValid = worker.renewLease(jobId, token, desiredVersion);
        boolean userValid = userLeaseToken == null || worker.renewUserLease(userId, userLeaseToken);
        if (jobValid && userValid) {
            return true;
        }
        worker.abandonIfSuperseded(jobId, token, desiredVersion);
        return false;
    }

    private List<NodeSubscriptionEntity> subscriptions(Long userId) {
        return subscriptionMapper.selectList(new LambdaQueryWrapper<NodeSubscriptionEntity>()
                .eq(NodeSubscriptionEntity::getUserId, userId));
    }

    private List<NodeProvisionJobEntity> unfinishedProvisionJobs(Long userId) {
        return provisionJobMapper.selectList(new LambdaQueryWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getUserId, userId)
                .ne(NodeProvisionJobEntity::getStatus, "SUCCESS"));
    }

    private static boolean hasRemoteTarget(NodeSubscriptionEntity subscription) {
        return subscription.getProviderClientId() != null
                || (subscription.getClientName() != null && !subscription.getClientName().isBlank());
    }

    private static boolean live(NodeSubscriptionEntity subscription, LocalDateTime now) {
        return "ACTIVE".equals(subscription.getStatus())
                && subscription.getExpiresAt() != null
                && subscription.getExpiresAt().isAfter(now);
    }
}
