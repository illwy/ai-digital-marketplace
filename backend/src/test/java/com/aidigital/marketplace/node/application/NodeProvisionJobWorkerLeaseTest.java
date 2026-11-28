package com.aidigital.marketplace.node.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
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

import com.aidigital.marketplace.node.infrastructure.entity.NodeProvisionJobEntity;
import com.aidigital.marketplace.node.infrastructure.entity.NodeSubscriptionEntity;
import com.aidigital.marketplace.identity.infrastructure.entity.UserEntity;
import com.aidigital.marketplace.identity.infrastructure.mapper.UserMapper;
import com.aidigital.marketplace.node.infrastructure.entity.NodeProductPlanEntity;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeProvisionJobMapper;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeSubscriptionMapper;
import com.aidigital.marketplace.order.application.OrderService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;

@ExtendWith(MockitoExtension.class)
class NodeProvisionJobWorkerLeaseTest {
    @BeforeAll
    static void initLambdaCache() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, NodeProvisionJobEntity.class);
        TableInfoHelper.initTableInfo(assistant, NodeSubscriptionEntity.class);
        TableInfoHelper.initTableInfo(assistant, UserEntity.class);
    }

    @Mock NodeProvisionJobMapper jobMapper;
    @Mock NodeSubscriptionMapper subscriptionMapper;
    @Mock OrderService orderService;
    @Mock UserMapper userMapper;

    private NodeProvisionJobWorker worker() {
        return new NodeProvisionJobWorker(jobMapper, subscriptionMapper, orderService, userMapper);
    }

    @Test
    void renewRequiresRunningTokenAndUnexpiredLease() {
        when(jobMapper.update(isNull(), any())).thenReturn(1);
        assertThat(worker().renewLease(7L, "lease-token")).isTrue();
        ArgumentCaptor<LambdaUpdateWrapper<NodeProvisionJobEntity>> update = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(jobMapper).update(isNull(), update.capture());
        assertThat(update.getValue().getSqlSegment()).contains("status", "lease_token", "lease_until");
        assertThat(update.getValue().getParamNameValuePairs().values()).contains("RUNNING", "lease-token");
    }

    @Test
    void publicationCheckpointIsFencedByLease() {
        when(jobMapper.update(isNull(), any())).thenReturn(1);
        assertThat(worker().savePublication(7L, "lease-token",
                "https://sub.k8izuh.com/s/token-123456789012345678901234567890")).isTrue();
        ArgumentCaptor<LambdaUpdateWrapper<NodeProvisionJobEntity>> update = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(jobMapper).update(isNull(), update.capture());
        assertThat(update.getValue().getSqlSegment()).contains("status", "lease_token", "lease_until");
        assertThat(update.getValue().getParamNameValuePairs().values()).contains("RUNNING", "lease-token", "PUBLISHED");
    }

    @Test
    void staleWorkerFailureDoesNotChangeJobOrOrder() {
        when(jobMapper.selectOne(any())).thenReturn(null);
        worker().fail(7L, "old-token", new IllegalStateException("late failure"));
        verify(jobMapper).selectOne(any());
        verify(jobMapper, never()).update(any(), any());
        verify(orderService, never()).markDelivered(any(), any());
    }

    @Test
    void finalPersistenceLocksAndRejectsDisabledUser() {
        NodeProvisionJobEntity lease = new NodeProvisionJobEntity();
        lease.setId(7L);
        lease.setStatus("RUNNING");
        lease.setLeaseToken("lease-token");
        lease.setLeaseUntil(LocalDateTime.now().plusMinutes(2));
        when(jobMapper.selectOne(any())).thenReturn(lease);
        UserEntity disabled = new UserEntity();
        disabled.setStatus("DISABLED");
        when(userMapper.selectOne(any())).thenReturn(disabled);

        assertThatThrownBy(() -> worker().persistProvision(
                7L, "lease-token", 42L, 3L, 9L, "market-u42-p3",
                new TwoSUiClientAdapter.RemoteClient(101L, "market-u42-p3", "[]", "vless://redacted"),
                new NodeProductPlanEntity(), LocalDateTime.now().plusDays(1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("user is disabled");
        verify(subscriptionMapper, never()).insert(any(NodeSubscriptionEntity.class));
    }

    @Test
    void markRemoteClientDisabledClearsRevokedSubscriptionUrlAndVersion() {
        when(jobMapper.update(isNull(), any())).thenReturn(1);
        assertThat(worker().markRemoteClientDisabled(7L, "lease-token")).isTrue();
        ArgumentCaptor<LambdaUpdateWrapper<NodeProvisionJobEntity>> update = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(jobMapper).update(isNull(), update.capture());
        assertThat(update.getValue().getSqlSet())
                .contains("publication_status", "subscription_url", "publication_version", "remote_client_id");
    }

    @Test
    void compensatingFailureRemainsRetryableWithoutMarkingOrderFailed() {
        NodeProvisionJobEntity job = new NodeProvisionJobEntity();
        job.setId(7L);
        job.setOrderId(9L);
        job.setStatus("RUNNING");
        job.setPublicationStatus("COMPENSATING");
        job.setLeaseToken("lease-token");
        job.setAttempts(5);
        when(jobMapper.selectOne(any())).thenReturn(job);
        when(jobMapper.update(isNull(), any())).thenReturn(1);

        worker().fail(7L, "lease-token", new IllegalStateException("gateway timeout"));

        assertThat(job.getStatus()).isEqualTo("RETRY");
        assertThat(job.getAttempts()).isEqualTo(5);
        verify(orderService, never()).markDelivered(any(), any());
    }

    @Test
    void markExpiredChecksExpiryOrderAndEntitlementVersionBeforeBump() {
        LocalDateTime expectedExpiry = LocalDateTime.of(2026, 1, 1, 0, 0);
        when(subscriptionMapper.update(isNull(), any())).thenReturn(1);

        boolean marked = worker().markExpired(4L, 3L, expectedExpiry, 10L, 2L);

        assertThat(marked).isTrue();
        ArgumentCaptor<LambdaUpdateWrapper<NodeSubscriptionEntity>> update = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(subscriptionMapper).update(isNull(), update.capture());
        assertThat(update.getValue().getSqlSegment())
                .contains("expires_at", "last_order_id", "entitlement_version");
        verify(jobMapper).bumpEntitlementRevision(3L);
    }
}
