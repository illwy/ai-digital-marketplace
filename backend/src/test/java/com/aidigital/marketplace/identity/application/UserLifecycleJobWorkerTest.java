package com.aidigital.marketplace.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.aidigital.marketplace.identity.infrastructure.entity.UserLifecycleJobEntity;
import com.aidigital.marketplace.identity.infrastructure.mapper.UserLifecycleJobMapper;
import com.aidigital.marketplace.node.infrastructure.entity.NodeProvisionJobEntity;
import com.aidigital.marketplace.node.infrastructure.entity.NodeSubscriptionEntity;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeProvisionJobMapper;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeSubscriptionMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;

@ExtendWith(MockitoExtension.class)
class UserLifecycleJobWorkerTest {
    @BeforeAll
    static void initLambdaCache() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, UserLifecycleJobEntity.class);
        TableInfoHelper.initTableInfo(assistant, NodeProvisionJobEntity.class);
        TableInfoHelper.initTableInfo(assistant, NodeSubscriptionEntity.class);
    }

    @Mock UserLifecycleJobMapper jobMapper;
    @Mock NodeSubscriptionMapper subscriptionMapper;
    @Mock NodeProvisionJobMapper publicationVersions;

    private UserLifecycleJobWorker worker() {
        return new UserLifecycleJobWorker(jobMapper, subscriptionMapper, publicationVersions);
    }

    @Test
    void remoteFailureRemainsRetryableAfterBackoffCap() {
        UserLifecycleJobEntity job = new UserLifecycleJobEntity();
        job.setId(9L);
        job.setUserId(42L);
        job.setStatus("RUNNING");
        job.setDesiredVersion(3L);
        job.setLeaseToken("lease-3");
        job.setLeaseUntil(LocalDateTime.now().plusMinutes(3));
        job.setAttempts(4);
        when(jobMapper.selectOne(any())).thenReturn(job);
        when(jobMapper.update(isNull(), any())).thenReturn(1);

        worker().fail(9L, "lease-3", 3L, new IllegalStateException("upstream unavailable"));

        ArgumentCaptor<LambdaUpdateWrapper<UserLifecycleJobEntity>> update = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(jobMapper).update(isNull(), update.capture());
        assertThat(update.getValue().getSqlSegment()).contains("status", "lease_token", "desired_version", "lease_until");
        assertThat(update.getValue().getParamNameValuePairs().values()).contains("RETRY", "lease-3", 3L);
    }

    @Test
    void lifecycleFailurePersistenceRedactsUrlsAndNodeCredentials() {
        assertThat(UserLifecycleJobWorker.redact(new IllegalStateException(
                "failed https://sub.k8izuh.com/s/very-secret-token vless://private-uuid@node hy2://private-password@node")))
                .doesNotContain("very-secret-token", "private-uuid", "private-password")
                .contains("[redacted-url]", "vless://[redacted]", "hy2://[redacted]");
    }

    @Test
    void finishRejectsStaleEntitlementRevisionWithoutOverwritingSubscription() {
        UserLifecycleJobEntity job = new UserLifecycleJobEntity();
        job.setId(9L);
        job.setUserId(42L);
        job.setStatus("RUNNING");
        job.setDesiredVersion(3L);
        job.setLeaseToken("lease-3");
        when(jobMapper.selectOne(any())).thenReturn(job);
        when(publicationVersions.lockEntitlementRevision(42L)).thenReturn(5L);

        boolean finished = worker().finish(
                9L, "lease-3", 3L, "https://sub.k8izuh.com/s/token-123456789012345678901234567890", 4L);

        assertThat(finished).isFalse();
        org.mockito.Mockito.verify(subscriptionMapper, org.mockito.Mockito.never()).update(isNull(), any());
        org.mockito.Mockito.verify(jobMapper, org.mockito.Mockito.never()).update(isNull(), any());
    }
}
