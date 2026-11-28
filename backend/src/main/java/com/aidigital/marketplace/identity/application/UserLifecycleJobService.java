package com.aidigital.marketplace.identity.application;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import com.aidigital.marketplace.node.infrastructure.entity.NodeSubscriptionEntity;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeSubscriptionMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

/**
 * Durable account disable and re-enable. One row per user keeps the latest desired
 * status. Remote effects use only currently active, unexpired subscriptions.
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
    private final String workerId = System.getenv().getOrDefault("HOSTNAME", "marketplace-lifecycle-worker");

    public UserLifecycleJobService(
            UserLifecycleJobMapper jobMapper,
            UserLifecycleJobWorker worker,
            NodeSubscriptionMapper subscriptionMapper,
            UserMapper userMapper,
            TwoSUiClientAdapter adapter,
            SubscriptionGatewayClient subscriptionGatewayClient,
            SubscriptionLifecycleGateway revocationGateway) {
        this.jobMapper = jobMapper;
        this.worker = worker;
        this.subscriptionMapper = subscriptionMapper;
        this.userMapper = userMapper;
        this.adapter = adapter;
        this.subscriptionGatewayClient = subscriptionGatewayClient;
        this.revocationGateway = revocationGateway;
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
            String token = UUID.randomUUID().toString();
            long version = listed.getDesiredVersion() == null ? 0L : listed.getDesiredVersion();
            if (!worker.claim(listed.getId(), workerId, token, version)) {
                continue;
            }
            try {
                apply(listed.getId(), token, version);
            } catch (RuntimeException ex) {
                worker.fail(listed.getId(), token, version, ex);
                log.warn("User lifecycle job {} failed", listed.getId());
            }
        }
    }

    public void apply(Long jobId, String token, long desiredVersion) {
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
        if (!stillCurrent(jobId, token, desiredVersion)) {
            return;
        }
        if ("DISABLED".equals(job.getDesiredStatus())) {
            disable(job, token, desiredVersion);
        } else if ("ENABLED".equals(job.getDesiredStatus())) {
            enable(job, token, desiredVersion);
        } else {
            throw new IllegalStateException("unsupported lifecycle status");
        }
    }

    private void disable(UserLifecycleJobEntity job, String token, long desiredVersion) {
        LocalDateTime now = LocalDateTime.now();
        for (NodeSubscriptionEntity subscription : subscriptions(job.getUserId())) {
            if (!live(subscription, now) || subscription.getProviderClientId() == null) {
                continue;
            }
            if (!stillCurrent(job.getId(), token, desiredVersion)) {
                return;
            }
            adapter.disable(NodePlanSnapshot.requireControlPlane(subscription), subscription);
        }
        if (!stillCurrent(job.getId(), token, desiredVersion)) {
            return;
        }
        if (!revoke(job, token, desiredVersion)) {
            return;
        }
        complete(job.getId(), token, desiredVersion, null);
    }

    private void enable(UserLifecycleJobEntity job, String token, long desiredVersion) {
        LocalDateTime now = LocalDateTime.now();
        List<SubscriptionGatewayClient.SubscriptionResource> resources = new ArrayList<>();
        for (NodeSubscriptionEntity subscription : subscriptions(job.getUserId())) {
            if (!live(subscription, now) || subscription.getProviderClientId() == null) {
                continue;
            }
            if (!stillCurrent(job.getId(), token, desiredVersion)) {
                return;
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
        if (!stillCurrent(job.getId(), token, desiredVersion)) {
            return;
        }
        if (!revoke(job, token, desiredVersion)) {
            return;
        }
        if (resources.isEmpty()) {
            complete(job.getId(), token, desiredVersion, null);
            return;
        }
        if (!stillCurrent(job.getId(), token, desiredVersion)) {
            return;
        }
        String url = publishFresh(job, token, desiredVersion, resources);
        if (url == null) {
            return;
        }
        complete(job.getId(), token, desiredVersion, url);
    }

    private String publishFresh(
            UserLifecycleJobEntity job,
            String token,
            long desiredVersion,
            List<SubscriptionGatewayClient.SubscriptionResource> resources) {
        UserEntity user = userMapper.selectById(job.getUserId());
        if (user == null || user.getUsername() == null || user.getUsername().isBlank()) {
            throw new IllegalStateException("lifecycle user is missing");
        }
        long minimum = subscriptionGatewayClient.currentVersion(job.getUserId());
        for (int attempt = 0; attempt < 4; attempt++) {
            if (!stillCurrent(job.getId(), token, desiredVersion)) {
                return null;
            }
            Long version = worker.allocatePublicationVersion(job.getId(), token, desiredVersion, minimum);
            if (version == null) {
                return null;
            }
            LocalDateTime expiresAt = resources.stream()
                    .map(SubscriptionGatewayClient.SubscriptionResource::expiresAt)
                    .filter(value -> value != null)
                    .max(Comparator.naturalOrder())
                    .orElse(null);
            try {
                return subscriptionGatewayClient.publish(
                        job.getUserId(), user.getUsername(), resources, expiresAt, version);
            } catch (SubscriptionGatewayClient.StaleSubscriptionVersionException stale) {
                minimum = subscriptionGatewayClient.currentVersion(job.getUserId());
            }
        }
        throw new IllegalStateException("subscription publish exceeded stale-version retries");
    }

    private boolean revoke(UserLifecycleJobEntity job, String token, long desiredVersion) {
        long remote = subscriptionGatewayClient.currentVersion(job.getUserId());
        Long match = remote > 0 ? remote : null;
        for (int attempt = 0; attempt < 4; attempt++) {
            Long publicationVersion = worker.allocatePublicationVersion(
                    job.getId(), token, desiredVersion, remote);
            if (publicationVersion == null) {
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

    private boolean stillCurrent(Long jobId, String token, long desiredVersion) {
        if (worker.renewLease(jobId, token, desiredVersion)) {
            return true;
        }
        worker.abandonIfSuperseded(jobId, token, desiredVersion);
        return false;
    }

    private List<NodeSubscriptionEntity> subscriptions(Long userId) {
        return subscriptionMapper.selectList(new LambdaQueryWrapper<NodeSubscriptionEntity>()
                .eq(NodeSubscriptionEntity::getUserId, userId));
    }

    private static boolean live(NodeSubscriptionEntity subscription, LocalDateTime now) {
        return "ACTIVE".equals(subscription.getStatus())
                && subscription.getExpiresAt() != null
                && subscription.getExpiresAt().isAfter(now);
    }
}
