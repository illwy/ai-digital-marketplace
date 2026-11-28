package com.aidigital.marketplace.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.aidigital.marketplace.TestAccounts;
import com.aidigital.marketplace.identity.application.AdminUserService;
import com.aidigital.marketplace.identity.application.UserLifecycleJobService;
import com.aidigital.marketplace.node.application.ControlPlaneUrlValidator;
import com.aidigital.marketplace.node.application.NodeProvisionJobWorker;
import com.aidigital.marketplace.node.application.NodeProvisioningService;
import com.aidigital.marketplace.node.application.SubscriptionGatewayClient;
import com.aidigital.marketplace.node.application.SubscriptionLifecycleGateway;
import com.aidigital.marketplace.node.application.TwoSUiClientAdapter;
import com.aidigital.marketplace.node.infrastructure.entity.NodeSubscriptionEntity;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeProvisionJobMapper;
import com.aidigital.marketplace.node.infrastructure.mapper.NodeSubscriptionMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class NodeCoordinationRegressionTest {

    private static final String CONTROL_PLANE_BASE_URL = "https://panel.example.com";
    private static final String LINKS_A = "[{\"uri\":\"vless://uuid-a@la02:443\"},{\"uri\":\"hysteria2://pw-a@la02:443\"}]";
    private static final String LINKS_B = "[{\"uri\":\"vless://uuid-b@la02:443\"},{\"uri\":\"hysteria2://pw-b@la02:443\"}]";

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        String mysqlHost = env("MYSQL_HOST", "localhost");
        String mysqlPort = env("MYSQL_PORT", "3307");
        String redisHost = env("REDIS_HOST", "localhost");
        registry.add(
                "spring.datasource.url",
                () -> "jdbc:mysql://"
                        + mysqlHost
                        + ":"
                        + mysqlPort
                        + "/marketplace_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false");
        registry.add("spring.datasource.username", () -> env("MYSQL_ROOT_USER", "root"));
        registry.add("spring.datasource.password", () -> env("MYSQL_ROOT_PASSWORD", "rootpass"));
        registry.add("spring.data.redis.host", () -> redisHost);
        registry.add("spring.data.redis.port", () -> env("REDIS_PORT", "6379"));
        registry.add("spring.data.redis.database", () -> "1");
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }

    @MockitoBean
    private ControlPlaneUrlValidator controlPlaneUrlValidator;

    @MockitoBean
    private TwoSUiClientAdapter adapter;

    @MockitoBean
    private SubscriptionGatewayClient subscriptionGatewayClient;

    @MockitoBean
    private SubscriptionLifecycleGateway subscriptionLifecycleGateway;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private NodeProvisioningService nodeProvisioningService;

    @Autowired
    private NodeProvisionJobWorker nodeProvisionJobWorker;

    @Autowired
    private UserLifecycleJobService userLifecycleJobService;

    @Autowired
    private AdminUserService adminUserService;

    @Autowired
    private NodeSubscriptionMapper subscriptionMapper;

    @Autowired
    private NodeProvisionJobMapper provisionJobMapper;

    @BeforeEach
    void cleanNodeTables() {
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 0");
        jdbcTemplate.execute("DELETE FROM node_provision_job");
        jdbcTemplate.execute("DELETE FROM node_subscription");
        jdbcTemplate.execute("DELETE FROM node_subscription_publication_sequence");
        jdbcTemplate.execute("DELETE FROM user_lifecycle_job");
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 1");
        reset(controlPlaneUrlValidator, adapter, subscriptionGatewayClient, subscriptionLifecycleGateway);
        when(controlPlaneUrlValidator.normalizeControlPlaneBaseUrl(CONTROL_PLANE_BASE_URL))
                .thenReturn(CONTROL_PLANE_BASE_URL);
    }

    @Test
    void n01_compensationClearsRevokedUrlAndRetryRepublishesNewerVersion() throws Exception {
        TestBuyer buyer = registerBuyer();
        String adminToken = loginAdmin();
        long productId = createNodeProduct(adminToken, 30, 3);
        long orderId = buyAndPayNodeOrder(buyer.token(), productId);

        String url1 = "https://sub.k8izuh.com/s/revoked-token-123456789012345678901234567890";
        String url2 = "https://sub.k8izuh.com/s/republished-token-123456789012345678901234567";
        AtomicInteger publishCount = new AtomicInteger();

        when(adapter.provision(any(), nullable(NodeSubscriptionEntity.class), any(), anyLong(), anyLong(), anyInt()))
                .thenAnswer(inv -> new TwoSUiClientAdapter.RemoteClient(
                        101L, inv.getArgument(2), LINKS_A, "vless://uuid-a@la02:443"));
        when(subscriptionGatewayClient.publish(eq(buyer.userId()), any(), any(), any(), anyLong()))
                .thenAnswer(inv -> {
                    if (publishCount.incrementAndGet() == 1) {
                        // Simulate user disabled mid-flight right before persistProvision
                        jdbcTemplate.update("UPDATE `user` SET status = 'DISABLED' WHERE id = ?", buyer.userId());
                        return url1;
                    }
                    return url2;
                });

        nodeProvisioningService.processPendingJobs();

        verify(subscriptionLifecycleGateway).revoke(eq(buyer.userId()), anyLong(), nullable(Long.class), anyLong());
        Map<String, Object> jobRow = jdbcTemplate.queryForMap(
                "SELECT status, publication_status, subscription_url, publication_version FROM node_provision_job WHERE order_id = ?",
                orderId);
        assertThat(jobRow.get("status")).isEqualTo("RETRY");
        assertThat(jobRow.get("publication_status")).isEqualTo("COMPENSATED");
        assertThat(jobRow.get("subscription_url")).isNull();
        assertThat(jobRow.get("publication_version")).isNull();

        jdbcTemplate.update("UPDATE `user` SET status = 'ENABLED' WHERE id = ?", buyer.userId());
        jdbcTemplate.update("UPDATE node_provision_job SET next_run_at = DATE_SUB(NOW(3), INTERVAL 1 SECOND) WHERE order_id = ?", orderId);
        nodeProvisioningService.processPendingJobs();

        assertThat(publishCount.get()).isEqualTo(2);
        Map<String, Object> subRow = jdbcTemplate.queryForMap(
                "SELECT status, subscription_url FROM node_subscription WHERE user_id = ? AND product_id = ?",
                buyer.userId(), productId);
        assertThat(subRow.get("status")).isEqualTo("ACTIVE");
        assertThat(subRow.get("subscription_url")).isEqualTo(url2);
    }

    @Test
    void n02_orphanRemoteClientFromUncommittedProvisionIsDisabledByUserLifecycle() throws Exception {
        TestBuyer buyer = registerBuyer();
        String adminToken = loginAdmin();
        long productId = createNodeProduct(adminToken, 30, 3);
        long orderId = buyAndPayNodeOrder(buyer.token(), productId);

        when(adapter.provision(any(), nullable(NodeSubscriptionEntity.class), any(), anyLong(), anyLong(), anyInt()))
                .thenThrow(new TwoSUiClientAdapter.NodeProviderException("timeout after panel created client"));

        nodeProvisioningService.processPendingJobs();

        Map<String, Object> jobRow = jdbcTemplate.queryForMap(
                "SELECT remote_client_id, remote_client_name, publication_status FROM node_provision_job WHERE order_id = ?",
                orderId);
        assertThat(jobRow.get("remote_client_id")).isNull();
        assertThat(jobRow.get("remote_client_name")).isEqualTo("market-u" + buyer.userId() + "-p" + productId);
        assertThat(jobRow.get("publication_status")).isEqualTo("PROVISIONING_REMOTE");

        adminUserService.updateStatus(buyer.userId(), "DISABLED");
        userLifecycleJobService.processDue();

        verify(adapter).disable(any(), org.mockito.ArgumentMatchers.argThat(target ->
                target.getProviderClientId() == null
                        && ("market-u" + buyer.userId() + "-p" + productId).equals(target.getClientName())));
        verify(subscriptionLifecycleGateway).revoke(eq(buyer.userId()), anyLong(), nullable(Long.class), anyLong());
        String afterStatus = jdbcTemplate.queryForObject(
                "SELECT publication_status FROM node_provision_job WHERE order_id = ?", String.class, orderId);
        assertThat(afterStatus).isEqualTo("REMOTE_DISABLED");
    }

    @Test
    void n03_durableCompensationRetriesAndPreservesOtherActiveProductOnRebuild() throws Exception {
        TestBuyer buyer = registerBuyer();
        String adminToken = loginAdmin();
        long productA = createNodeProduct(adminToken, 30, 3);
        long productB = createNodeProduct(adminToken, 30, 3);

        String urlA = "https://sub.k8izuh.com/s/product-a-token-1234567890123456789012345";
        String urlB = "https://sub.k8izuh.com/s/product-b-token-1234567890123456789012345";
        String urlRebuild = "https://sub.k8izuh.com/s/rebuild-ab-token-123456789012345678901234";

        when(adapter.provision(any(), nullable(NodeSubscriptionEntity.class), any(), anyLong(), anyLong(), anyInt()))
                .thenAnswer(inv -> {
                    String name = inv.getArgument(2);
                    long cid = name.endsWith("-p" + productA) ? 101L : 202L;
                    String links = name.endsWith("-p" + productA) ? LINKS_A : LINKS_B;
                    return new TwoSUiClientAdapter.RemoteClient(cid, name, links, "vless://ok");
                });
        when(subscriptionGatewayClient.publish(eq(buyer.userId()), any(), any(), any(), anyLong()))
                .thenReturn(urlA, urlB);

        // Deliver A and initial B so both are committed active entitlements
        buyAndPayNodeOrder(buyer.token(), productA);
        buyAndPayNodeOrder(buyer.token(), productB);
        nodeProvisioningService.processPendingJobs();

        // Renewal order for B starts, publishes, then DB expiry advances concurrently before persistProvision -> triggers compensation
        long subBId = jdbcTemplate.queryForObject(
                "SELECT id FROM node_subscription WHERE user_id = ? AND product_id = ?",
                Long.class, buyer.userId(), productB);
        JsonNode renewResp = post("/api/v1/node-subscriptions/" + subBId + "/renew", buyer.token(), null);
        long renewOrderId = renewResp.path("data").path("id").asLong();
        post("/api/v1/orders/" + renewOrderId + "/payments", buyer.token(), Map.of("channel", "SANDBOX"));

        // Bump attempts to 4 to prove COMPENSATING refuses terminal FAILED
        jdbcTemplate.update("UPDATE node_provision_job SET attempts = 4 WHERE order_id = ?", renewOrderId);

        AtomicInteger stage = new AtomicInteger();
        when(subscriptionGatewayClient.publish(eq(buyer.userId()), any(), any(), any(), anyLong()))
                .thenAnswer(inv -> {
                    int call = stage.incrementAndGet();
                    if (call == 1) {
                        // First publish inside renewal: advance committed expires_at in DB so persistProvision fails while user is ENABLED
                        jdbcTemplate.update(
                                "UPDATE node_subscription SET expires_at = DATE_ADD(expires_at, INTERVAL 90 DAY) WHERE user_id = ? AND product_id = ?",
                                buyer.userId(), productB);
                        return urlB;
                    }
                    if (call == 2) {
                        // Compensation rebuild fails transiently on S03
                        throw new IllegalStateException("S03 transient 503 during compensation");
                    }
                    List<SubscriptionGatewayClient.SubscriptionResource> resources = inv.getArgument(2);
                    assertThat(resources).extracting(SubscriptionGatewayClient.SubscriptionResource::resourceKey)
                            .containsExactlyInAnyOrder(Long.toString(productA), Long.toString(productB));
                    return urlRebuild;
                });

        nodeProvisioningService.processPendingJobs();

        // Must stay RETRY + COMPENSATING even though attempts reached 5, and must NOT revoke whole user
        verify(subscriptionLifecycleGateway, never()).revoke(anyLong(), anyLong(), any(), anyLong());
        Map<String, Object> midJob = jdbcTemplate.queryForMap(
                "SELECT status, publication_status, attempts FROM node_provision_job WHERE order_id = ?", renewOrderId);
        assertThat(midJob.get("status")).isEqualTo("RETRY");
        assertThat(midJob.get("publication_status")).isEqualTo("COMPENSATING");
        assertThat(((Number) midJob.get("attempts")).intValue()).isEqualTo(5);

        // Next run completes durable compensation by restoring B's S04 and rebuilding S03 with {A, B}, then proceeds or clears
        jdbcTemplate.update("UPDATE node_provision_job SET next_run_at = DATE_SUB(NOW(3), INTERVAL 1 SECOND) WHERE order_id = ?", renewOrderId);
        when(subscriptionGatewayClient.publish(eq(buyer.userId()), any(), any(), any(), anyLong()))
                .thenAnswer(inv -> {
                    List<SubscriptionGatewayClient.SubscriptionResource> resources = inv.getArgument(2);
                    assertThat(resources).extracting(SubscriptionGatewayClient.SubscriptionResource::resourceKey)
                            .containsExactlyInAnyOrder(Long.toString(productA), Long.toString(productB));
                    return urlRebuild;
                });
        nodeProvisioningService.processPendingJobs();

        verify(subscriptionLifecycleGateway, never()).revoke(anyLong(), anyLong(), any(), anyLong());
        String subAUrl = jdbcTemplate.queryForObject(
                "SELECT subscription_url FROM node_subscription WHERE user_id = ? AND product_id = ?",
                String.class, buyer.userId(), productA);
        assertThat(subAUrl).isEqualTo(urlRebuild);
    }

    @Test
    void n04_concurrentRenewalPreventsStaleExpiryAndConvergesRemoteState() throws Exception {
        TestBuyer buyer = registerBuyer();
        String adminToken = loginAdmin();
        long productId = createNodeProduct(adminToken, 30, 3);
        long orderId = buyAndPayNodeOrder(buyer.token(), productId);

        when(adapter.provision(any(), nullable(NodeSubscriptionEntity.class), any(), anyLong(), anyLong(), anyInt()))
                .thenReturn(new TwoSUiClientAdapter.RemoteClient(101L, "market-u1-p1", LINKS_A, "vless://ok"));
        when(subscriptionGatewayClient.publish(eq(buyer.userId()), any(), any(), any(), anyLong()))
                .thenReturn("https://sub.k8izuh.com/s/token-n04-123456789012345678901234567890");

        nodeProvisioningService.processPendingJobs();

        // Simulate stale expiry snapshot captured when expires_at was in the past (version 1)
        LocalDateTime staleExpires = LocalDateTime.now().minusMinutes(5).withNano(0);
        jdbcTemplate.update(
                "UPDATE node_subscription SET expires_at = ?, entitlement_version = 1 WHERE user_id = ? AND product_id = ?",
                staleExpires, buyer.userId(), productId);
        long subId = jdbcTemplate.queryForObject(
                "SELECT id FROM node_subscription WHERE user_id = ? AND product_id = ?",
                Long.class, buyer.userId(), productId);

        // Concurrent renewal delivers & advances expires_at + entitlement_version to 2
        JsonNode renewResp = post("/api/v1/node-subscriptions/" + subId + "/renew", buyer.token(), null);
        long renewOrderId = renewResp.path("data").path("id").asLong();
        post("/api/v1/orders/" + renewOrderId + "/payments", buyer.token(), Map.of("channel", "SANDBOX"));
        nodeProvisioningService.processPendingJobs();

        // Stale expiry CAS must fail against updated expires_at / last_order_id / entitlement_version
        boolean staleMarked = nodeProvisionJobWorker.markExpired(subId, buyer.userId(), staleExpires, orderId, 1L);
        assertThat(staleMarked).isFalse();

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT status, last_order_id, entitlement_version FROM node_subscription WHERE id = ?", subId);
        assertThat(row.get("status")).isEqualTo("ACTIVE");
        assertThat(((Number) row.get("last_order_id")).longValue()).isEqualTo(renewOrderId);
        assertThat(((Number) row.get("entitlement_version")).longValue()).isEqualTo(2L);
    }

    @Test
    void n05_twoPaidRenewalsSerializeAndAccumulateFullDuration() throws Exception {
        TestBuyer buyer = registerBuyer();
        String adminToken = loginAdmin();
        long productId = createNodeProduct(adminToken, 30, 3);
        buyAndPayNodeOrder(buyer.token(), productId);

        when(adapter.provision(any(), nullable(NodeSubscriptionEntity.class), any(), anyLong(), anyLong(), anyInt()))
                .thenAnswer(inv -> new TwoSUiClientAdapter.RemoteClient(
                        101L, inv.getArgument(2), LINKS_A, "vless://ok"));
        when(subscriptionGatewayClient.publish(eq(buyer.userId()), any(), any(), any(), anyLong()))
                .thenReturn("https://sub.k8izuh.com/s/token-n05-123456789012345678901234567890");

        LocalDateTime beforeStart = LocalDateTime.now();
        nodeProvisioningService.processPendingJobs();

        long subId = jdbcTemplate.queryForObject(
                "SELECT id FROM node_subscription WHERE user_id = ? AND product_id = ?",
                Long.class, buyer.userId(), productId);

        // Two paid renewals queued simultaneously before either runs
        JsonNode r1 = post("/api/v1/node-subscriptions/" + subId + "/renew", buyer.token(), null);
        long renew1 = r1.path("data").path("id").asLong();
        post("/api/v1/orders/" + renew1 + "/payments", buyer.token(), Map.of("channel", "SANDBOX"));

        JsonNode r2 = post("/api/v1/node-subscriptions/" + subId + "/renew", buyer.token(), null);
        long renew2 = r2.path("data").path("id").asLong();
        post("/api/v1/orders/" + renew2 + "/payments", buyer.token(), Map.of("channel", "SANDBOX"));

        nodeProvisioningService.processPendingJobs();

        NodeSubscriptionEntity latest = subscriptionMapper.selectById(subId);
        assertThat(latest.getStatus()).isEqualTo("ACTIVE");
        // Initial 30d + Renewal 1 (30d) + Renewal 2 (30d) = 90d from start
        assertThat(latest.getExpiresAt()).isAfter(beforeStart.plusDays(89));
        assertThat(latest.getEntitlementVersion()).isEqualTo(3L);
        assertThat(get("/api/v1/orders/" + renew1, buyer.token()).path("data").path("deliveryStatus").asText())
                .isEqualTo("DELIVERED");
        assertThat(get("/api/v1/orders/" + renew2, buyer.token()).path("data").path("deliveryStatus").asText())
                .isEqualTo("DELIVERED");
    }

    @Test
    void n06_lifecycleEnableRecollectsFreshSubscriptionsWhenEntitlementChangesMidPublish() throws Exception {
        TestBuyer buyer = registerBuyer();
        String adminToken = loginAdmin();
        long productA = createNodeProduct(adminToken, 30, 3);
        long productB = createNodeProduct(adminToken, 30, 3);

        when(adapter.provision(any(), nullable(NodeSubscriptionEntity.class), any(), anyLong(), anyLong(), anyInt()))
                .thenAnswer(inv -> {
                    String name = inv.getArgument(2);
                    long cid = name.endsWith("-p" + productA) ? 101L : 202L;
                    String links = name.endsWith("-p" + productA) ? LINKS_A : LINKS_B;
                    return new TwoSUiClientAdapter.RemoteClient(cid, name, links, "vless://ok");
                });
        when(subscriptionGatewayClient.publish(eq(buyer.userId()), any(), any(), any(), anyLong()))
                .thenReturn("https://sub.k8izuh.com/s/token-init-12345678901234567890123456789");

        buyAndPayNodeOrder(buyer.token(), productA);
        nodeProvisioningService.processPendingJobs();

        // Disable user cleanly first
        adminUserService.updateStatus(buyer.userId(), "DISABLED");
        userLifecycleJobService.processDue();

        // Re-enable user: during first enable publish (containing only {A}), simulate concurrent commitment of product B
        AtomicBoolean injectedB = new AtomicBoolean(false);
        List<List<String>> publishedResourceKeys = new ArrayList<>();
        String finalUrl = "https://sub.k8izuh.com/s/token-final-ab-12345678901234567890123456";

        when(subscriptionGatewayClient.publish(eq(buyer.userId()), any(), any(), any(), anyLong()))
                .thenAnswer(inv -> {
                    List<SubscriptionGatewayClient.SubscriptionResource> resources = inv.getArgument(2);
                    publishedResourceKeys.add(resources.stream()
                            .map(SubscriptionGatewayClient.SubscriptionResource::resourceKey).toList());
                    if (injectedB.compareAndSet(false, true)) {
                        jdbcTemplate.update(
                                "INSERT INTO node_subscription (user_id, product_id, last_order_id, client_name, provider_client_id, traffic_bytes, device_limit, region, expires_at, api_base_url, web_path, inbound_ids_json, clash_config, status, entitlement_version) "
                                        + "VALUES (?, ?, 9999, ?, 202, 1024, 3, 'LA', DATE_ADD(NOW(3), INTERVAL 30 DAY), ?, '/app/', '[1]', ?, 'ACTIVE', 1)",
                                buyer.userId(), productB, "market-u" + buyer.userId() + "-p" + productB,
                                CONTROL_PLANE_BASE_URL, LINKS_B);
                        provisionJobMapper.bumpEntitlementRevision(buyer.userId());
                        return "https://sub.k8izuh.com/s/token-stale-a-12345678901234567890123456";
                    }
                    return finalUrl;
                });

        adminUserService.updateStatus(buyer.userId(), "ENABLED");
        userLifecycleJobService.processDue();

        // First publish had only {A} and was rejected by entitlement_revision guard; second re-collected {A, B} and succeeded!
        assertThat(publishedResourceKeys).hasSize(2);
        assertThat(publishedResourceKeys.get(0)).containsExactly(Long.toString(productA));
        assertThat(publishedResourceKeys.get(1)).containsExactlyInAnyOrder(
                Long.toString(productA), Long.toString(productB));

        String urlA = jdbcTemplate.queryForObject(
                "SELECT subscription_url FROM node_subscription WHERE user_id = ? AND product_id = ?",
                String.class, buyer.userId(), productA);
        String urlB = jdbcTemplate.queryForObject(
                "SELECT subscription_url FROM node_subscription WHERE user_id = ? AND product_id = ?",
                String.class, buyer.userId(), productB);
        assertThat(urlA).isEqualTo(finalUrl);
        assertThat(urlB).isEqualTo(finalUrl);
    }

    private TestBuyer registerBuyer() throws Exception {
        String name = "n" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        JsonNode reg = TestAccounts.register(rest, objectMapper, redis, name, "node-test");
        String token = reg.path("data").path("accessToken").asText();
        long userId = jdbcTemplate.queryForObject("SELECT id FROM `user` WHERE username = ?", Long.class, name);
        return new TestBuyer(userId, token);
    }

    private String loginAdmin() throws Exception {
        JsonNode admin = post("/api/v1/auth/login", null, Map.of("username", "admin", "password", "test-admin-password"));
        return admin.path("data").path("accessToken").asText();
    }

    private long createNodeProduct(String adminToken, int durationDays, int deviceLimit) throws Exception {
        JsonNode category = post("/api/v1/admin/categories", adminToken,
                Map.of("name", "节点-" + UUID.randomUUID().toString().substring(0, 6), "sortOrder", 1, "status", "ENABLED"));
        long categoryId = category.path("data").path("id").asLong();
        JsonNode product = post("/api/v1/admin/products", adminToken, Map.of(
                "categoryId", categoryId,
                "name", "节点套餐-" + UUID.randomUUID().toString().substring(0, 6),
                "description", "node",
                "priceFen", 1990,
                "deliveryType", "NODE_SUBSCRIPTION",
                "status", "ON_SALE"));
        long productId = product.path("data").path("id").asLong();
        post("/api/v1/admin/inventory-items", adminToken, Map.of(
                "productId", productId,
                "contents", List.of("SEAT-1-" + productId, "SEAT-2-" + productId, "SEAT-3-" + productId, "SEAT-4-" + productId),
                "remark", "seats"));
        post("/api/v1/admin/node-plans", adminToken, Map.of(
                "productId", productId,
                "apiBaseUrl", CONTROL_PLANE_BASE_URL,
                "webPath", "/app/",
                "inboundIdsJson", "[1,2]",
                "trafficBytes", 1024,
                "durationDays", durationDays,
                "deviceLimit", deviceLimit,
                "region", "Los Angeles",
                "enabled", true));
        return productId;
    }

    private long buyAndPayNodeOrder(String buyerToken, long productId) throws Exception {
        JsonNode order = post("/api/v1/orders", buyerToken, Map.of("productId", productId));
        long orderId = order.path("data").path("id").asLong();
        post("/api/v1/orders/" + orderId + "/payments", buyerToken, Map.of("channel", "SANDBOX"));
        return orderId;
    }

    private JsonNode post(String path, String token, Object body) throws Exception {
        ResponseEntity<String> response = exchange(path, HttpMethod.POST, token, body);
        assertThat(response.getStatusCode().is2xxSuccessful()).as("POST %s -> %s", path, response.getBody()).isTrue();
        return objectMapper.readTree(response.getBody());
    }

    private JsonNode get(String path, String token) throws Exception {
        ResponseEntity<String> response = exchange(path, HttpMethod.GET, token, null);
        assertThat(response.getStatusCode().is2xxSuccessful()).as("GET %s -> %s", path, response.getBody()).isTrue();
        return objectMapper.readTree(response.getBody());
    }

    private ResponseEntity<String> exchange(String path, HttpMethod method, String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return rest.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }

    private record TestBuyer(long userId, String token) {}
}
