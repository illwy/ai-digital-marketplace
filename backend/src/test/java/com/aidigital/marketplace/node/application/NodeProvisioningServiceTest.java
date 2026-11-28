package com.aidigital.marketplace.node.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.lenient;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import com.aidigital.marketplace.node.api.dto.NodeProvisionJobView;
import com.aidigital.marketplace.node.infrastructure.entity.NodeProductPlanEntity;
import com.aidigital.marketplace.node.infrastructure.entity.NodeProvisionJobEntity;
import com.aidigital.marketplace.node.infrastructure.entity.NodeSubscriptionEntity;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeProvisionJobMapper;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeSubscriptionMapper;
import com.aidigital.marketplace.identity.application.UserQueryService;
import com.aidigital.marketplace.identity.infrastructure.entity.UserEntity;
import com.aidigital.marketplace.identity.infrastructure.mapper.UserMapper;
import com.aidigital.marketplace.identity.security.AuthUser;
import com.aidigital.marketplace.order.application.OrderService;
import com.aidigital.marketplace.order.infrastructure.entity.OrderEntity;
import com.aidigital.marketplace.order.infrastructure.entity.OrderItemEntity;
import com.aidigital.marketplace.order.infrastructure.mapper.OrderItemMapper;
import com.aidigital.marketplace.shared.web.ApiException;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;

@ExtendWith(MockitoExtension.class)
class NodeProvisioningServiceTest {

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, NodeProvisionJobEntity.class);
        TableInfoHelper.initTableInfo(assistant, NodeSubscriptionEntity.class);
    }

    @Mock
    private NodeSubscriptionMapper subscriptionMapper;
    @Mock
    private NodeProvisionJobMapper jobMapper;
    @Mock
    private OrderItemMapper orderItemMapper;
    @Mock
    private OrderService orderService;
    @Mock
    private TwoSUiClientAdapter adapter;
    @Mock
    private UserQueryService userQueryService;
    @Mock
    private UserMapper userMapper;
    @Mock
    private SubscriptionGatewayClient subscriptionGatewayClient;
    @Mock
    private SubscriptionLifecycleGateway subscriptionLifecycleGateway;

    private NodeProvisioningService nodeProvisioningService;

    @BeforeEach
    void setUp() {
        NodeProvisionJobWorker worker = new NodeProvisionJobWorker(jobMapper, subscriptionMapper, orderService, userMapper);
        lenient().when(subscriptionGatewayClient.publish(anyLong(), any(), any(), any(), anyLong()))
                .thenReturn("https://sub.k8izuh.com/s/test-subscription-token-12345678901234567890");
        lenient().when(userQueryService.loadEnabled(anyLong()))
                .thenReturn(new AuthUser(1L, "test-user", "hash", "test-user", true, java.util.List.of("USER")));
        UserEntity enabled = new UserEntity();
        enabled.setStatus("ENABLED");
        lenient().when(userMapper.selectOne(any())).thenReturn(enabled);
        lenient().when(subscriptionMapper.selectList(any())).thenReturn(java.util.List.of());
        lenient().when(jobMapper.selectList(any())).thenReturn(java.util.List.of());
        lenient().when(jobMapper.incrementPublicationVersion(anyLong(), anyLong())).thenReturn(1);
        lenient().when(jobMapper.getIncrementedPublicationVersion()).thenReturn(1L);
        lenient().when(jobMapper.acquireUserCoordinatorLease(anyLong(), any(), any(), any(), any())).thenReturn(1);
        lenient().when(jobMapper.renewUserCoordinatorLease(anyLong(), any(), any(), any())).thenReturn(1);
        lenient().when(jobMapper.releaseUserCoordinatorLease(anyLong(), any())).thenReturn(1);
        nodeProvisioningService = new NodeProvisioningService(
                subscriptionMapper, jobMapper, orderItemMapper, orderService, adapter, worker, userQueryService,
                subscriptionGatewayClient, subscriptionLifecycleGateway);
    }

    @Test
    void enqueueInsertsUniqueJobWithoutCurrentPlan() {
        OrderEntity order = order(10L, 3L);
        when(orderItemMapper.selectOne(any())).thenReturn(item(10L, 7L));
        when(jobMapper.selectOne(any())).thenReturn(null);

        nodeProvisioningService.enqueuePaidOrder(order);

        ArgumentCaptor<NodeProvisionJobEntity> captor = ArgumentCaptor.forClass(NodeProvisionJobEntity.class);
        verify(jobMapper).insert(captor.capture());
        assertThat(captor.getValue().getOrderId()).isEqualTo(10L);
        assertThat(captor.getValue().getProductId()).isEqualTo(7L);
        assertThat(captor.getValue().getAction()).isEqualTo("PROVISION");
        assertThat(captor.getValue().getStatus()).isEqualTo("PENDING");
    }

    @Test
    void enqueueWorksWhenCurrentPlanDeletedIfSnapshotExists() {
        when(orderItemMapper.selectOne(any())).thenReturn(item(10L, 7L));
        when(jobMapper.selectOne(any())).thenReturn(null);

        nodeProvisioningService.enqueuePaidOrder(order(10L, 3L));

        verify(jobMapper).insert(any(NodeProvisionJobEntity.class));
    }

    @Test
    void enqueueIsIdempotentWhenJobExists() {
        when(orderItemMapper.selectOne(any())).thenReturn(item(10L, 7L));
        when(jobMapper.selectOne(any())).thenReturn(new NodeProvisionJobEntity());

        nodeProvisioningService.enqueuePaidOrder(order(10L, 3L));

        verify(jobMapper, never()).insert(any(NodeProvisionJobEntity.class));
    }

    @Test
    void enqueueSwallowsDuplicateKey() {
        when(orderItemMapper.selectOne(any())).thenReturn(item(10L, 7L));
        when(jobMapper.selectOne(any())).thenReturn(null);
        when(jobMapper.insert(any(NodeProvisionJobEntity.class))).thenThrow(new DuplicateKeyException("dup"));

        nodeProvisioningService.enqueuePaidOrder(order(10L, 3L));

        verify(jobMapper).insert(any(NodeProvisionJobEntity.class));
    }

    @Test
    void retryDoesNotChangeSuccessfulJob() {
        NodeProvisionJobEntity job = job(1L, "SUCCESS", 1);
        when(jobMapper.selectById(1L)).thenReturn(job);
        NodeProvisionJobView view = nodeProvisioningService.retryJob(1L);

        assertThat(view.status()).isEqualTo("SUCCESS");
        verify(jobMapper, never()).updateById(any(NodeProvisionJobEntity.class));
    }

    @Test
    void retryMarksFailedJobForRerun() {
        NodeProvisionJobEntity job = job(1L, "FAILED", 5);
        when(jobMapper.selectById(1L)).thenReturn(job);
        when(jobMapper.update(isNull(), any())).thenReturn(1);
        NodeProvisionJobView view = nodeProvisioningService.retryJob(1L);

        assertThat(view.status()).isEqualTo("RETRY");
        verify(jobMapper).update(isNull(), any());
    }

    @Test
    void retryMissingJobFails() {
        when(jobMapper.selectById(8L)).thenReturn(null);
        assertThatThrownBy(() -> nodeProvisioningService.retryJob(8L))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("NODE_JOB_NOT_FOUND");
    }

    @Test
    void getMineRejectsOtherUsers() {
        NodeSubscriptionEntity entity = new NodeSubscriptionEntity();
        entity.setId(4L);
        entity.setUserId(2L);
        when(subscriptionMapper.selectById(4L)).thenReturn(entity);

        assertThatThrownBy(() -> nodeProvisioningService.getMine(3L, 4L))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("NODE_SUBSCRIPTION_NOT_FOUND");
    }

    @Test
    void processPendingJobsCreatesSubscriptionAndDelivers() {
        NodeProvisionJobEntity job = job(1L, "PENDING", 0);
        when(jobMapper.selectList(any())).thenReturn(java.util.List.of(job));
        when(jobMapper.update(isNull(), any())).thenReturn(1);
        when(jobMapper.selectById(1L)).thenReturn(job);
        when(jobMapper.selectOne(any())).thenReturn(job);
        when(orderItemMapper.selectOne(any())).thenReturn(item(10L, 7L));
        when(subscriptionMapper.selectOne(any())).thenReturn(null);
        when(adapter.provision(any(), isNull(), any(), anyLong(), anyLong(), anyInt()))
                .thenReturn(new TwoSUiClientAdapter.RemoteClient(
                        99L, "market-u3-p7", "[{\"uri\":\"vless://x\"}]", "vless://x"));

        nodeProvisioningService.processPendingJobs();

        ArgumentCaptor<NodeSubscriptionEntity> captor = ArgumentCaptor.forClass(NodeSubscriptionEntity.class);
        verify(subscriptionMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("ACTIVE");
        assertThat(captor.getValue().getProviderClientId()).isEqualTo(99L);
        assertThat(captor.getValue().getSubscriptionUrl())
                .isEqualTo("https://sub.k8izuh.com/s/test-subscription-token-12345678901234567890");
        assertThat(captor.getValue().getApiBaseUrl()).isEqualTo("https://panel.example");
        verify(orderService).markDelivered(10L, "DELIVERED");
    }

    @Test
    void processPendingJobsUsesOrderSnapshotInsteadOfCurrentPlan() {
        NodeProvisionJobEntity job = job(1L, "PENDING", 0);
        when(jobMapper.selectList(any())).thenReturn(java.util.List.of(job));
        when(jobMapper.update(isNull(), any())).thenReturn(1);
        when(jobMapper.selectById(1L)).thenReturn(job);
        when(jobMapper.selectOne(any())).thenReturn(job);
        OrderItemEntity snapshot = item(10L, 7L);
        snapshot.setNodeDurationDays(7);
        snapshot.setNodeTrafficBytes(2048L);
        snapshot.setNodeDeviceLimit(1);
        snapshot.setNodeApiBaseUrl("https://old-panel.example");
        snapshot.setNodeWebPath("/old/");
        snapshot.setNodeInboundIdsJson("[9]");
        when(orderItemMapper.selectOne(any())).thenReturn(snapshot);
        when(subscriptionMapper.selectOne(any())).thenReturn(null);
        when(adapter.provision(any(), isNull(), any(), anyLong(), anyLong(), anyInt()))
                .thenReturn(new TwoSUiClientAdapter.RemoteClient(
                        99L, "market-u3-p7", "[]", "https://sub.example/old"));

        nodeProvisioningService.processPendingJobs();

        ArgumentCaptor<NodeProductPlanEntity> planCaptor = ArgumentCaptor.forClass(NodeProductPlanEntity.class);
        verify(adapter).provision(planCaptor.capture(), isNull(), any(), anyLong(), anyLong(), anyInt());
        assertThat(planCaptor.getValue().getApiBaseUrl()).isEqualTo("https://old-panel.example");
        assertThat(planCaptor.getValue().getDurationDays()).isEqualTo(7);
        assertThat(planCaptor.getValue().getTrafficBytes()).isEqualTo(2048L);
    }

    @Test
    void processPendingJobsFailsClosedOnIncompleteSnapshot() {
        NodeProvisionJobEntity job = job(1L, "PENDING", 0);
        when(jobMapper.selectList(any())).thenReturn(java.util.List.of(job));
        when(jobMapper.update(isNull(), any())).thenReturn(1);
        when(jobMapper.selectById(1L)).thenReturn(job);
        when(jobMapper.selectOne(any())).thenReturn(job);
        OrderItemEntity incomplete = item(10L, 7L);
        incomplete.setNodeApiBaseUrl(null);
        when(orderItemMapper.selectOne(any())).thenReturn(incomplete);

        nodeProvisioningService.processPendingJobs();

        verify(adapter, never()).provision(any(), any(), any(), anyLong(), anyLong(), anyInt());
        verify(jobMapper, org.mockito.Mockito.atLeastOnce()).update(isNull(), any());
        assertThat(job.getStatus()).isEqualTo("RETRY");
        assertThat(job.getLastError()).contains("快照");
    }

    @Test
    void processPendingJobsReusesStoredExpiryAfterRemoteSuccessLocalFailure() {
        LocalDateTime stored = LocalDateTime.of(2026, 1, 1, 0, 0);
        NodeProvisionJobEntity job = job(1L, "RETRY", 1);
        job.setTargetExpiresAt(stored);
        when(jobMapper.selectList(any())).thenReturn(java.util.List.of(job));
        when(jobMapper.update(isNull(), any())).thenReturn(1);
        when(jobMapper.selectById(1L)).thenReturn(job);
        when(jobMapper.selectOne(any())).thenReturn(job);
        when(orderItemMapper.selectOne(any())).thenReturn(item(10L, 7L));
        when(subscriptionMapper.selectOne(any())).thenReturn(null);
        when(adapter.provision(any(), isNull(), any(), anyLong(), eq(stored.atZone(java.time.ZoneId.systemDefault()).toEpochSecond()), anyInt()))
                .thenReturn(new TwoSUiClientAdapter.RemoteClient(99L, "market-u3-p7", "[]", "vless://x"));

        nodeProvisioningService.processPendingJobs();

        verify(adapter).provision(any(), isNull(), any(), anyLong(),
                eq(stored.atZone(java.time.ZoneId.systemDefault()).toEpochSecond()), anyInt());
        verify(subscriptionMapper).insert(any(NodeSubscriptionEntity.class));
    }

    @Test
    void processPendingJobsReusesPersistedRemoteClientAfterPublicationRetry() {
        NodeProvisionJobEntity job = job(1L, "RETRY", 1);
        job.setRemoteClientId(99L);
        job.setRemoteClientName("market-u3-p7");
        job.setRemoteLinksJson("[]");
        job.setRemotePrimaryUri("vless://panel");
        job.setPublicationStatus("REMOTE_READY");
        when(jobMapper.selectList(any())).thenReturn(java.util.List.of(job));
        when(jobMapper.update(isNull(), any())).thenReturn(1);
        when(jobMapper.selectById(1L)).thenReturn(job);
        when(jobMapper.selectOne(any())).thenReturn(job);
        when(orderItemMapper.selectOne(any())).thenReturn(item(10L, 7L));
        when(subscriptionMapper.selectOne(any())).thenReturn(null);

        nodeProvisioningService.processPendingJobs();

        verify(adapter, never()).provision(any(), any(), any(), anyLong(), anyLong(), anyInt());
        verify(subscriptionGatewayClient).publish(eq(3L), any(), any(), any(), eq(1L));
        verify(subscriptionMapper).insert(any(NodeSubscriptionEntity.class));
        assertThat(job.getPublicationStatus()).isEqualTo("REMOTE_READY");
    }

    @Test
    void retryAfterCommittedButUnacknowledgedPublishAdvancesVersionAndReusesRemoteClient() {
        NodeProvisionJobEntity job = job(31L, "RETRY", 1);
        job.setRemoteClientId(99L);
        job.setRemoteClientName("market-u3-p7");
        job.setRemoteLinksJson("[]");
        job.setRemotePrimaryUri("vless://panel");
        job.setPublicationStatus("REMOTE_READY");
        job.setPublicationVersion(4L);
        when(jobMapper.selectList(any())).thenReturn(List.of(job));
        when(jobMapper.update(isNull(), any())).thenReturn(1);
        when(jobMapper.selectById(31L)).thenReturn(job);
        when(jobMapper.selectOne(any())).thenReturn(job);
        when(jobMapper.incrementPublicationVersion(anyLong(), anyLong())).thenReturn(1);
        when(jobMapper.getIncrementedPublicationVersion()).thenReturn(6L);
        when(orderItemMapper.selectOne(any())).thenReturn(item(10L, 7L));
        when(subscriptionMapper.selectOne(any())).thenReturn(null);
        when(subscriptionGatewayClient.currentVersion(3L)).thenReturn(4L);

        nodeProvisioningService.processPendingJobs();

        verify(adapter, never()).provision(any(), any(), any(), anyLong(), anyLong(), anyInt());
        verify(subscriptionGatewayClient).publish(eq(3L), any(), any(), any(), eq(6L));
    }

    @Test
    void publicationAggregatesActiveProductCredentialsForSameUser() {
        NodeProvisionJobEntity job = job(21L, "PENDING", 0);
        NodeSubscriptionEntity otherProduct = new NodeSubscriptionEntity();
        otherProduct.setUserId(3L);
        otherProduct.setProductId(8L);
        otherProduct.setClientName("market-u3-p8");
        otherProduct.setClashConfig("[{\"uri\":\"vless://other-vless@la02:443\"},{\"uri\":\"hysteria2://other-hy2@la02:443\"}]");
        otherProduct.setExpiresAt(LocalDateTime.now().plusDays(20));
        otherProduct.setStatus("ACTIVE");
        NodeProvisionJobEntity historicalSuccess = job(19L, "SUCCESS", 0);
        historicalSuccess.setProductId(8L);
        historicalSuccess.setRemoteClientId(99L);
        historicalSuccess.setRemoteClientName("obsolete-client");
        historicalSuccess.setRemoteLinksJson("[{\"uri\":\"vless://obsolete-vless@la02:443\"},{\"uri\":\"hysteria2://obsolete-hy2@la02:443\"}]");
        historicalSuccess.setTargetExpiresAt(LocalDateTime.now().plusDays(90));
        when(jobMapper.selectList(any())).thenReturn(List.of(job), List.of(job, historicalSuccess));
        when(jobMapper.update(isNull(), any())).thenReturn(1);
        when(jobMapper.selectById(21L)).thenReturn(job);
        when(jobMapper.selectOne(any())).thenReturn(job);
        when(orderItemMapper.selectOne(any())).thenReturn(item(10L, 7L));
        when(subscriptionMapper.selectOne(any())).thenReturn(null);
        when(subscriptionMapper.selectList(any())).thenReturn(List.of(otherProduct));
        when(adapter.provision(any(), isNull(), any(), anyLong(), anyLong(), anyInt()))
                .thenReturn(new TwoSUiClientAdapter.RemoteClient(101L, "market-u3-p7",
                        "[{\"uri\":\"vless://current-vless@la02:443\"},{\"uri\":\"hysteria2://current-hy2@la02:443\"}]",
                        "vless://current-vless@la02:443"));

        nodeProvisioningService.processPendingJobs();

        ArgumentCaptor<List<SubscriptionGatewayClient.SubscriptionResource>> resources = ArgumentCaptor.forClass(List.class);
        verify(subscriptionGatewayClient).publish(eq(3L), any(), resources.capture(), any(), anyLong());
        assertThat(resources.getValue()).hasSize(2);
        assertThat(resources.getValue().stream().map(SubscriptionGatewayClient.SubscriptionResource::resourceKey)
                .collect(Collectors.toSet())).isEqualTo(Set.of("7", "8"));
        assertThat(resources.getValue().stream().map(SubscriptionGatewayClient.SubscriptionResource::linksJson)
                .collect(Collectors.joining(" ")))
                .contains("current-vless", "other-vless", "current-hy2", "other-hy2")
                .doesNotContain("obsolete-vless", "obsolete-hy2");
    }

    @Test
    void processPendingJobsRetriesThenFailsOrder() {
        NodeProvisionJobEntity job = job(1L, "PENDING", 4);
        when(jobMapper.selectList(any())).thenReturn(java.util.List.of(job));
        when(jobMapper.update(isNull(), any())).thenReturn(1);
        when(jobMapper.selectById(1L)).thenReturn(job);
        when(jobMapper.selectOne(any())).thenReturn(job);
        when(orderItemMapper.selectOne(any())).thenReturn(item(10L, 7L));
        when(subscriptionMapper.selectOne(any())).thenReturn(null);
        when(adapter.provision(any(), nullable(NodeSubscriptionEntity.class), any(), anyLong(), anyLong(), anyInt()))
                .thenThrow(new TwoSUiClientAdapter.NodeProviderException("2S-UI down"));
        when(orderService.require(10L)).thenReturn(order(10L, 3L));

        nodeProvisioningService.processPendingJobs();

        verify(jobMapper, org.mockito.Mockito.atLeastOnce()).update(isNull(), any());
        assertThat(job.getStatus()).isEqualTo("FAILED");
        assertThat(job.getAttempts()).isEqualTo(5);
        verify(orderService).markDelivered(10L, "FAILED");
        verify(subscriptionMapper, never()).insert(any(NodeSubscriptionEntity.class));
    }

    @Test
    void disabledUserIsRejectedBeforeAnyNodeProvisioningCall() {
        NodeProvisionJobEntity job = job(1L, "PENDING", 0);
        when(jobMapper.selectList(any())).thenReturn(List.of(job));
        when(jobMapper.update(isNull(), any())).thenReturn(1);
        when(jobMapper.selectById(1L)).thenReturn(job);
        when(jobMapper.selectOne(any())).thenReturn(job);
        when(orderItemMapper.selectOne(any())).thenReturn(item(10L, 7L));
        when(subscriptionMapper.selectOne(any())).thenReturn(null);
        when(userQueryService.loadEnabled(3L)).thenThrow(new IllegalStateException("user is disabled"));

        nodeProvisioningService.processPendingJobs();

        verify(adapter, never()).provision(any(), any(), any(), anyLong(), anyLong(), anyInt());
        verify(subscriptionGatewayClient, never()).publish(anyLong(), any(), any(), any(), anyLong());
    }

    @Test
    void disabledUserPersistenceRaceDisablesRemoteClientAndRevokesPublishedSubscription() {
        NodeProvisionJobEntity job = job(51L, "PENDING", 0);
        when(jobMapper.selectList(any())).thenReturn(List.of(job));
        when(jobMapper.update(isNull(), any())).thenReturn(1);
        when(jobMapper.selectById(51L)).thenReturn(job);
        when(jobMapper.selectOne(any())).thenReturn(job);
        when(jobMapper.incrementPublicationVersion(anyLong(), anyLong())).thenReturn(1);
        when(jobMapper.getIncrementedPublicationVersion()).thenReturn(2L, 3L);
        when(orderItemMapper.selectOne(any())).thenReturn(item(10L, 7L));
        when(subscriptionMapper.selectOne(any())).thenReturn(null);
        when(subscriptionGatewayClient.currentVersion(3L)).thenReturn(1L, 2L);
        UserEntity disabled = new UserEntity();
        disabled.setStatus("DISABLED");
        when(userMapper.selectOne(any())).thenReturn(disabled);
        when(adapter.provision(any(), isNull(), any(), anyLong(), anyLong(), anyInt()))
                .thenReturn(new TwoSUiClientAdapter.RemoteClient(101L, "market-u3-p7",
                        "[{\"uri\":\"vless://u@la02:443\"},{\"uri\":\"hysteria2://p@la02:443\"}]",
                        "vless://u@la02:443"));

        nodeProvisioningService.processPendingJobs();

        verify(adapter).disable(any(), any(NodeSubscriptionEntity.class));
        verify(subscriptionLifecycleGateway).revoke(eq(3L), eq(51L), eq(2L), eq(3L));
    }

    @Test
    void expireSubscriptionsUsesSubscriptionControlPlane() {
        NodeSubscriptionEntity expired = expiredSub();
        expired.setApiBaseUrl("https://old-panel.example");
        expired.setWebPath("/old/");
        when(subscriptionMapper.selectList(any())).thenReturn(java.util.List.of(expired));
        when(subscriptionMapper.selectById(4L)).thenReturn(expired);
        when(subscriptionMapper.update(isNull(), any())).thenReturn(1);

        nodeProvisioningService.expireSubscriptions();

        ArgumentCaptor<NodeProductPlanEntity> planCaptor = ArgumentCaptor.forClass(NodeProductPlanEntity.class);
        verify(adapter).disable(planCaptor.capture(), eq(expired));
        assertThat(planCaptor.getValue().getApiBaseUrl()).isEqualTo("https://old-panel.example");
        assertThat(planCaptor.getValue().getWebPath()).isEqualTo("/old/");
    }

    @Test
    void expireSubscriptionsFailsClosedWithoutControlPlaneSnapshot() {
        NodeSubscriptionEntity expired = expiredSub();
        when(subscriptionMapper.selectList(any())).thenReturn(java.util.List.of(expired));
        when(subscriptionMapper.selectById(4L)).thenReturn(expired);
        when(subscriptionMapper.update(isNull(), any())).thenReturn(1);

        nodeProvisioningService.expireSubscriptions();

        verify(adapter, never()).disable(any(), any());
        verify(subscriptionMapper).update(isNull(), any());
    }

    @Test
    void expireSubscriptionsKeepsActiveWhenDisableFails() {
        NodeSubscriptionEntity expired = expiredSub();
        expired.setApiBaseUrl("https://old-panel.example");
        expired.setWebPath("/old/");
        when(subscriptionMapper.selectList(any())).thenReturn(java.util.List.of(expired));
        when(subscriptionMapper.selectById(4L)).thenReturn(expired);
        org.mockito.Mockito.doThrow(new TwoSUiClientAdapter.NodeProviderException("down"))
                .when(adapter).disable(any(), any());
        when(subscriptionMapper.update(isNull(), any())).thenReturn(1);

        nodeProvisioningService.expireSubscriptions();

        assertThat(expired.getStatus()).isEqualTo("ACTIVE");
        verify(subscriptionMapper).update(isNull(), any());
    }

    private static OrderEntity order(long id, long userId) {
        OrderEntity entity = new OrderEntity();
        entity.setId(id);
        entity.setUserId(userId);
        return entity;
    }

    private static OrderItemEntity item(long orderId, long productId) {
        OrderItemEntity entity = new OrderItemEntity();
        entity.setOrderId(orderId);
        entity.setProductId(productId);
        entity.setDeliveryType("NODE_SUBSCRIPTION");
        entity.setNodeDurationDays(30);
        entity.setNodeTrafficBytes(1024L);
        entity.setNodeDeviceLimit(3);
        entity.setNodeApiBaseUrl("https://panel.example");
        entity.setNodeWebPath("/app/");
        entity.setNodeInboundIdsJson("[1]");
        return entity;
    }

    private static NodeSubscriptionEntity expiredSub() {
        NodeSubscriptionEntity expired = new NodeSubscriptionEntity();
        expired.setId(4L);
        expired.setUserId(3L);
        expired.setProductId(7L);
        expired.setLastOrderId(10L);
        expired.setEntitlementVersion(1L);
        expired.setStatus("ACTIVE");
        expired.setExpiresAt(LocalDateTime.now().minusHours(1));
        return expired;
    }

    private static NodeProvisionJobEntity job(long id, String status, int attempts) {
        NodeProvisionJobEntity entity = new NodeProvisionJobEntity();
        entity.setId(id);
        entity.setOrderId(10L);
        entity.setUserId(3L);
        entity.setProductId(7L);
        entity.setAction("PROVISION");
        entity.setStatus(status);
        entity.setAttempts(attempts);
        entity.setNextRunAt(LocalDateTime.now().minusSeconds(1));
        return entity;
    }
}
