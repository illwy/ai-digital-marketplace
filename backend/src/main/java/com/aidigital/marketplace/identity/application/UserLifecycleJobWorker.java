package com.aidigital.marketplace.identity.application;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aidigital.marketplace.identity.infrastructure.entity.UserLifecycleJobEntity;
import com.aidigital.marketplace.identity.infrastructure.mapper.UserLifecycleJobMapper;
import com.aidigital.marketplace.node.infrastructure.entity.NodeProvisionJobEntity;
import com.aidigital.marketplace.node.infrastructure.entity.NodeSubscriptionEntity;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeProvisionJobMapper;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeSubscriptionMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;

@Service
public class UserLifecycleJobWorker {

    static final int MAX_ATTEMPTS = 5;

    private final UserLifecycleJobMapper jobMapper;
    private final NodeSubscriptionMapper subscriptionMapper;
    private final NodeProvisionJobMapper publicationVersions;

    public UserLifecycleJobWorker(
            UserLifecycleJobMapper jobMapper,
            NodeSubscriptionMapper subscriptionMapper,
            NodeProvisionJobMapper publicationVersions) {
        this.jobMapper = jobMapper;
        this.subscriptionMapper = subscriptionMapper;
        this.publicationVersions = publicationVersions;
    }

    @Transactional
    public boolean acquireUserLease(Long userId, String owner, String token) {
        if (userId == null) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        publicationVersions.ensureUserCoordinationRow(userId);
        return publicationVersions.acquireUserCoordinatorLease(userId, owner, token, now.plusMinutes(10), now) == 1;
    }

    @Transactional
    public boolean renewUserLease(Long userId, String token) {
        if (userId == null || token == null) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        return publicationVersions.renewUserCoordinatorLease(userId, token, now.plusMinutes(10), now) == 1;
    }

    @Transactional
    public void releaseUserLease(Long userId, String token) {
        if (userId == null || token == null) {
            return;
        }
        publicationVersions.releaseUserCoordinatorLease(userId, token);
    }

    public long currentEntitlementRevision(Long userId) {
        Long rev = publicationVersions.getEntitlementRevision(userId);
        return rev == null ? 0L : rev;
    }

    @Transactional
    public void enqueue(Long userId, String desiredStatus) {
        LocalDateTime now = LocalDateTime.now();
        UserLifecycleJobEntity existing = jobMapper.selectOne(new LambdaQueryWrapper<UserLifecycleJobEntity>()
                .eq(UserLifecycleJobEntity::getUserId, userId)
                .last("FOR UPDATE"));
        if (existing == null) {
            UserLifecycleJobEntity created = new UserLifecycleJobEntity();
            created.setUserId(userId);
            created.setDesiredStatus(desiredStatus);
            created.setDesiredVersion(1L);
            created.setStatus("PENDING");
            created.setAttempts(0);
            created.setNextRunAt(now);
            created.setCreatedAt(now);
            created.setUpdatedAt(now);
            try {
                jobMapper.insert(created);
                return;
            } catch (DuplicateKeyException ignored) {
                existing = jobMapper.selectOne(new LambdaQueryWrapper<UserLifecycleJobEntity>()
                        .eq(UserLifecycleJobEntity::getUserId, userId)
                        .last("FOR UPDATE"));
                if (existing == null) {
                    throw ignored;
                }
            }
        }
        coalesce(existing, desiredStatus, now);
    }

    @Transactional
    public boolean claim(Long jobId, String owner, String token, long desiredVersion) {
        LocalDateTime now = LocalDateTime.now();
        return jobMapper.update(null, new LambdaUpdateWrapper<UserLifecycleJobEntity>()
                .eq(UserLifecycleJobEntity::getId, jobId)
                .eq(UserLifecycleJobEntity::getDesiredVersion, desiredVersion)
                .and(w -> w.in(UserLifecycleJobEntity::getStatus, List.of("PENDING", "RETRY"))
                        .le(UserLifecycleJobEntity::getNextRunAt, now)
                        .or(x -> x.eq(UserLifecycleJobEntity::getStatus, "RUNNING")
                                .and(y -> y.isNull(UserLifecycleJobEntity::getLeaseUntil)
                                        .or(z -> z.lt(UserLifecycleJobEntity::getLeaseUntil, now)))))
                .set(UserLifecycleJobEntity::getStatus, "RUNNING")
                .set(UserLifecycleJobEntity::getLeaseOwner, owner)
                .set(UserLifecycleJobEntity::getLeaseToken, token)
                .set(UserLifecycleJobEntity::getLeaseUntil, now.plusMinutes(10))
                .set(UserLifecycleJobEntity::getUpdatedAt, now)) == 1;
    }

    @Transactional
    public boolean renewLease(Long jobId, String token, long desiredVersion) {
        LocalDateTime now = LocalDateTime.now();
        return jobMapper.update(null, new LambdaUpdateWrapper<UserLifecycleJobEntity>()
                .eq(UserLifecycleJobEntity::getId, jobId)
                .eq(UserLifecycleJobEntity::getStatus, "RUNNING")
                .eq(UserLifecycleJobEntity::getLeaseToken, token)
                .eq(UserLifecycleJobEntity::getDesiredVersion, desiredVersion)
                .gt(UserLifecycleJobEntity::getLeaseUntil, now)
                .set(UserLifecycleJobEntity::getLeaseUntil, now.plusMinutes(10))
                .set(UserLifecycleJobEntity::getUpdatedAt, now)) == 1;
    }

    @Transactional
    public boolean abandonIfSuperseded(Long jobId, String token, long claimedVersion) {
        LocalDateTime now = LocalDateTime.now();
        return jobMapper.update(null, new LambdaUpdateWrapper<UserLifecycleJobEntity>()
                .eq(UserLifecycleJobEntity::getId, jobId)
                .eq(UserLifecycleJobEntity::getStatus, "RUNNING")
                .eq(UserLifecycleJobEntity::getLeaseToken, token)
                .ne(UserLifecycleJobEntity::getDesiredVersion, claimedVersion)
                .set(UserLifecycleJobEntity::getStatus, "PENDING")
                .set(UserLifecycleJobEntity::getNextRunAt, now)
                .set(UserLifecycleJobEntity::getLeaseOwner, null)
                .set(UserLifecycleJobEntity::getLeaseToken, null)
                .set(UserLifecycleJobEntity::getLeaseUntil, null)
                .set(UserLifecycleJobEntity::getUpdatedAt, now)) == 1;
    }

    @Transactional
    public Long allocatePublicationVersion(Long jobId, String token, long desiredVersion, long minimumVersion) {
        LocalDateTime now = LocalDateTime.now();
        UserLifecycleJobEntity job = jobMapper.selectOne(new LambdaQueryWrapper<UserLifecycleJobEntity>()
                .eq(UserLifecycleJobEntity::getId, jobId)
                .eq(UserLifecycleJobEntity::getStatus, "RUNNING")
                .eq(UserLifecycleJobEntity::getLeaseToken, token)
                .eq(UserLifecycleJobEntity::getDesiredVersion, desiredVersion)
                .gt(UserLifecycleJobEntity::getLeaseUntil, now)
                .last("FOR UPDATE"));
        if (job == null) {
            return null;
        }
        publicationVersions.incrementPublicationVersion(job.getUserId(), minimumVersion);
        long version = publicationVersions.getIncrementedPublicationVersion();
        int changed = jobMapper.update(null, new LambdaUpdateWrapper<UserLifecycleJobEntity>()
                .eq(UserLifecycleJobEntity::getId, jobId)
                .eq(UserLifecycleJobEntity::getStatus, "RUNNING")
                .eq(UserLifecycleJobEntity::getLeaseToken, token)
                .eq(UserLifecycleJobEntity::getDesiredVersion, desiredVersion)
                .gt(UserLifecycleJobEntity::getLeaseUntil, LocalDateTime.now())
                .set(UserLifecycleJobEntity::getPublicationVersion, version)
                .set(UserLifecycleJobEntity::getUpdatedAt, LocalDateTime.now()));
        return changed == 1 ? version : null;
    }

    @Transactional
    public boolean finish(Long jobId, String token, long desiredVersion, String subscriptionUrl) {
        return finish(jobId, token, desiredVersion, subscriptionUrl, null);
    }

    @Transactional
    public boolean finish(
            Long jobId,
            String token,
            long desiredVersion,
            String subscriptionUrl,
            Long expectedEntitlementRevision) {
        LocalDateTime now = LocalDateTime.now();
        UserLifecycleJobEntity job = jobMapper.selectOne(new LambdaQueryWrapper<UserLifecycleJobEntity>()
                .eq(UserLifecycleJobEntity::getId, jobId)
                .eq(UserLifecycleJobEntity::getStatus, "RUNNING")
                .eq(UserLifecycleJobEntity::getLeaseToken, token)
                .eq(UserLifecycleJobEntity::getDesiredVersion, desiredVersion)
                .gt(UserLifecycleJobEntity::getLeaseUntil, now)
                .last("FOR UPDATE"));
        if (job == null) {
            return false;
        }
        if (expectedEntitlementRevision != null) {
            publicationVersions.ensureUserCoordinationRow(job.getUserId());
            Long lockedRevision = publicationVersions.lockEntitlementRevision(job.getUserId());
            long currentRevision = lockedRevision == null ? 0L : lockedRevision;
            if (currentRevision != expectedEntitlementRevision) {
                return false;
            }
        }
        LambdaUpdateWrapper<NodeSubscriptionEntity> subUpdate = new LambdaUpdateWrapper<NodeSubscriptionEntity>()
                .eq(NodeSubscriptionEntity::getUserId, job.getUserId())
                .set(NodeSubscriptionEntity::getSubscriptionUrl, subscriptionUrl)
                .set(NodeSubscriptionEntity::getUpdatedAt, now);
        if (subscriptionUrl != null) {
            subUpdate.eq(NodeSubscriptionEntity::getStatus, "ACTIVE");
        }
        subscriptionMapper.update(null, subUpdate);
        int changed = jobMapper.update(null, new LambdaUpdateWrapper<UserLifecycleJobEntity>()
                .eq(UserLifecycleJobEntity::getId, jobId)
                .eq(UserLifecycleJobEntity::getStatus, "RUNNING")
                .eq(UserLifecycleJobEntity::getLeaseToken, token)
                .eq(UserLifecycleJobEntity::getDesiredVersion, desiredVersion)
                .gt(UserLifecycleJobEntity::getLeaseUntil, now)
                .set(UserLifecycleJobEntity::getStatus, "SUCCESS")
                .set(UserLifecycleJobEntity::getAppliedVersion, desiredVersion)
                .set(UserLifecycleJobEntity::getLastError, null)
                .set(UserLifecycleJobEntity::getLeaseOwner, null)
                .set(UserLifecycleJobEntity::getLeaseToken, null)
                .set(UserLifecycleJobEntity::getLeaseUntil, null)
                .set(UserLifecycleJobEntity::getUpdatedAt, now));
        if (changed != 1) {
            throw new IllegalStateException("user lifecycle lease was replaced before persistence");
        }
        return true;
    }

    @Transactional
    public void markProvisionJobRemoteDisabled(Long provisionJobId) {
        if (provisionJobId == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        publicationVersions.update(null, new LambdaUpdateWrapper<NodeProvisionJobEntity>()
                .eq(NodeProvisionJobEntity::getId, provisionJobId)
                .ne(NodeProvisionJobEntity::getStatus, "SUCCESS")
                .set(NodeProvisionJobEntity::getPublicationStatus, "REMOTE_DISABLED")
                .set(NodeProvisionJobEntity::getSubscriptionUrl, null)
                .set(NodeProvisionJobEntity::getPublicationVersion, null)
                .set(NodeProvisionJobEntity::getRemoteClientId, null)
                .set(NodeProvisionJobEntity::getRemoteLinksJson, null)
                .set(NodeProvisionJobEntity::getRemotePrimaryUri, null)
                .set(NodeProvisionJobEntity::getUpdatedAt, now));
    }

    @Transactional
    public void fail(Long jobId, String token, long desiredVersion, RuntimeException ex) {
        LocalDateTime now = LocalDateTime.now();
        UserLifecycleJobEntity job = jobMapper.selectOne(new LambdaQueryWrapper<UserLifecycleJobEntity>()
                .eq(UserLifecycleJobEntity::getId, jobId)
                .eq(UserLifecycleJobEntity::getStatus, "RUNNING")
                .eq(UserLifecycleJobEntity::getLeaseToken, token)
                .eq(UserLifecycleJobEntity::getDesiredVersion, desiredVersion)
                .gt(UserLifecycleJobEntity::getLeaseUntil, now));
        if (job == null) {
            return;
        }
        int attempts = Math.min(MAX_ATTEMPTS, job.getAttempts() == null ? 1 : job.getAttempts() + 1);
        // Lifecycle side effects must keep retrying until S04 and S03 converge.
        // attempts caps the backoff at five minutes; it is not a terminal retry limit.
        String status = "RETRY";
        LocalDateTime nextRunAt = now.plusSeconds(Math.min(300, attempts * 30L));
        jobMapper.update(null, new LambdaUpdateWrapper<UserLifecycleJobEntity>()
                .eq(UserLifecycleJobEntity::getId, jobId)
                .eq(UserLifecycleJobEntity::getStatus, "RUNNING")
                .eq(UserLifecycleJobEntity::getLeaseToken, token)
                .eq(UserLifecycleJobEntity::getDesiredVersion, desiredVersion)
                .gt(UserLifecycleJobEntity::getLeaseUntil, now)
                .set(UserLifecycleJobEntity::getAttempts, attempts)
                .set(UserLifecycleJobEntity::getStatus, status)
                .set(UserLifecycleJobEntity::getNextRunAt, nextRunAt)
                .set(UserLifecycleJobEntity::getLastError, redact(ex))
                .set(UserLifecycleJobEntity::getLeaseOwner, null)
                .set(UserLifecycleJobEntity::getLeaseToken, null)
                .set(UserLifecycleJobEntity::getLeaseUntil, null)
                .set(UserLifecycleJobEntity::getUpdatedAt, now));
    }

    static String redact(RuntimeException ex) {
        String message = ex.getMessage();
        if (message == null || message.isBlank()) {
            message = ex.getClass().getSimpleName();
        }
        String redacted = message
                .replaceAll("(?i)bearer\\s+[A-Za-z0-9._-]+", "bearer [redacted]")
                .replaceAll("(?i)(token|password|secret|authorization|x-internal-token|idempotency-key)\\s*[:=]\\s*\\S+",
                        "$1=[redacted]")
                .replaceAll("(?i)(?:hysteria2|hy2)://\\S+", "hy2://[redacted]")
                .replaceAll("(?i)vless://\\S+", "vless://[redacted]")
                .replaceAll("(?i)https?://\\S+", "[redacted-url]");
        return redacted.substring(0, Math.min(redacted.length(), 500));
    }

    private void coalesce(UserLifecycleJobEntity existing, String desiredStatus, LocalDateTime now) {
        long nextVersion = (existing.getDesiredVersion() == null ? 0L : existing.getDesiredVersion()) + 1L;
        boolean leaseActive = "RUNNING".equals(existing.getStatus())
                && existing.getLeaseUntil() != null
                && existing.getLeaseUntil().isAfter(now);
        LambdaUpdateWrapper<UserLifecycleJobEntity> update = new LambdaUpdateWrapper<UserLifecycleJobEntity>()
                .eq(UserLifecycleJobEntity::getId, existing.getId())
                .eq(UserLifecycleJobEntity::getDesiredVersion, existing.getDesiredVersion())
                .set(UserLifecycleJobEntity::getDesiredStatus, desiredStatus)
                .set(UserLifecycleJobEntity::getDesiredVersion, nextVersion)
                .set(UserLifecycleJobEntity::getAttempts, 0)
                .set(UserLifecycleJobEntity::getNextRunAt, now)
                .set(UserLifecycleJobEntity::getLastError, null)
                .set(UserLifecycleJobEntity::getPublicationVersion, null)
                .set(UserLifecycleJobEntity::getUpdatedAt, now);
        if (leaseActive) {
            update.eq(UserLifecycleJobEntity::getStatus, "RUNNING");
        } else {
            update.set(UserLifecycleJobEntity::getStatus, "PENDING")
                    .set(UserLifecycleJobEntity::getLeaseOwner, null)
                    .set(UserLifecycleJobEntity::getLeaseToken, null)
                    .set(UserLifecycleJobEntity::getLeaseUntil, null);
        }
        int changed = jobMapper.update(null, update);
        if (changed != 1) {
            throw new IllegalStateException("user lifecycle desired version changed during enqueue");
        }
    }
}
