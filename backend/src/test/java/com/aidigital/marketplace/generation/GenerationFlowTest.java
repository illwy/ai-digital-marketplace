package com.aidigital.marketplace.generation;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.aidigital.marketplace.TestAccounts;
import com.aidigital.marketplace.generation.application.GenerationSettlement;
import com.aidigital.marketplace.generation.application.GenerationTaskProcessor;
import com.aidigital.marketplace.generation.application.NoOpGenerationSettlement;
import com.aidigital.marketplace.generation.infrastructure.adapter.GenericHttpMediaProviderAdapter;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaAssetDraft;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaProviderAdapter;
import com.aidigital.marketplace.generation.infrastructure.adapter.MediaProviderResult;
import com.aidigital.marketplace.generation.infrastructure.adapter.Sub2ApiMediaProviderAdapter;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class GenerationFlowTest {

    private static HttpServer fakeProvider;
    private static final AtomicInteger syncSubmitCalls = new AtomicInteger();
    private static final AtomicInteger asyncSubmitCalls = new AtomicInteger();
    private static final AtomicInteger asyncQueryCalls = new AtomicInteger();

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        String mysqlHost = env("MYSQL_HOST", "generation-verification-mysql");
        String mysqlPort = env("MYSQL_PORT", "3306");
        String mysqlDatabase = env("MYSQL_DATABASE", "marketplace_test");
        String redisHost = env("REDIS_HOST", "generation-verification-redis");
        registry.add(
                "spring.datasource.url",
                () -> "jdbc:mysql://"
                        + mysqlHost
                        + ":"
                        + mysqlPort
                        + "/"
                        + mysqlDatabase
                        + "?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false");
        registry.add("spring.datasource.username", () -> env("MYSQL_ROOT_USER", "root"));
        registry.add("spring.datasource.password", () -> env("MYSQL_ROOT_PASSWORD", "generation-test-only"));
        registry.add("spring.data.redis.host", () -> redisHost);
        registry.add("spring.data.redis.port", () -> env("REDIS_PORT", "6379"));
        registry.add("spring.data.redis.database", () -> "1");
        registry.add("app.generation.worker-enabled", () -> "false");
        registry.add("app.generation.allow-private-addresses", () -> "true");
        registry.add("app.generation.https-only", () -> "false");
    }

    @BeforeAll
    static void startFakeProvider() throws IOException {
        fakeProvider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fakeProvider.createContext("/sync-image", GenerationFlowTest::handleSyncImage);
        fakeProvider.createContext("/async-video/submit", GenerationFlowTest::handleAsyncSubmit);
        fakeProvider.createContext("/async-video/jobs", GenerationFlowTest::handleAsyncQuery);
        fakeProvider.start();
    }

    @AfterAll
    static void stopFakeProvider() {
        if (fakeProvider != null) {
            fakeProvider.stop(0);
        }
    }

    @BeforeEach
    void resetFakeProviderCounters() {
        syncSubmitCalls.set(0);
        asyncSubmitCalls.set(0);
        asyncQueryCalls.set(0);
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private GenerationTaskProcessor taskProcessor;

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    void generationAdminEndpointsRequireAuthenticationAndAdminRole() throws Exception {
        ResponseEntity<String> anonymous = exchange(
                "/api/v1/admin/generation-providers", HttpMethod.GET, null, null, null);
        assertThat(anonymous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(read(anonymous).path("error").path("code").asText()).isEqualTo("UNAUTHORIZED");

        String userToken = registerUser().path("data").path("accessToken").asText();
        ResponseEntity<String> user = exchange(
                "/api/v1/admin/generation-providers", HttpMethod.GET, userToken, null, null);
        assertThat(user.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(read(user).path("error").path("code").asText()).isEqualTo("FORBIDDEN");

        assertThat(applicationContext.getBeansOfType(GenerationSettlement.class).values())
                .singleElement()
                .isInstanceOf(NoOpGenerationSettlement.class);
        assertThat(applicationContext.getBeansOfType(MediaProviderAdapter.class).values())
                .hasSize(2)
                .extracting(Object::getClass)
                .containsExactlyInAnyOrder(GenericHttpMediaProviderAdapter.class, Sub2ApiMediaProviderAdapter.class);
    }

    @Test
    void adminCanCreateProviderAndModelsAndIdempotencyRejectsKeyReuseAcrossModels() throws Exception {
        String adminToken = adminToken();
        long providerId = createProvider(adminToken, "SYNC").path("data").path("id").asLong();
        long imageModelId = createModel(adminToken, providerId, "IMAGE", "image-replay")
                .path("data").path("id").asLong();
        long videoModelId = createModel(adminToken, providerId, "VIDEO", "video-replay")
                .path("data").path("id").asLong();

        String userToken = registerUser().path("data").path("accessToken").asText();
        String key = "generation-replay-" + UUID.randomUUID();
        Map<String, Object> imageRequest = Map.of("modelId", imageModelId, "prompt", "a cat");

        ResponseEntity<String> first = exchange(
                "/api/v1/generation-tasks", HttpMethod.POST, userToken, imageRequest, key);
        ResponseEntity<String> replay = exchange(
                "/api/v1/generation-tasks", HttpMethod.POST, userToken, imageRequest, key);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(read(replay).path("data").path("id").asLong())
                .isEqualTo(read(first).path("data").path("id").asLong());

        ResponseEntity<String> reusedForDifferentModel = exchange(
                "/api/v1/generation-tasks",
                HttpMethod.POST,
                userToken,
                Map.of("modelId", videoModelId, "prompt", "a cat"),
                key);
        assertThat(reusedForDifferentModel.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(read(reusedForDifferentModel).path("error").path("code").asText())
                .isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void userCannotReadOrCancelAnotherUsersTask() throws Exception {
        String adminToken = adminToken();
        long providerId = createProvider(adminToken, "SYNC").path("data").path("id").asLong();
        long modelId = createModel(adminToken, providerId, "IMAGE", "image-isolation")
                .path("data").path("id").asLong();

        String ownerToken = registerUser().path("data").path("accessToken").asText();
        String otherToken = registerUser().path("data").path("accessToken").asText();
        JsonNode created = post(
                "/api/v1/generation-tasks", ownerToken, Map.of("modelId", modelId, "prompt", "private task"));
        long taskId = created.path("data").path("id").asLong();

        ResponseEntity<String> detail = exchange(
                "/api/v1/generation-tasks/" + taskId, HttpMethod.GET, otherToken, null, null);
        ResponseEntity<String> cancel = exchange(
                "/api/v1/generation-tasks/" + taskId + "/cancel", HttpMethod.POST, otherToken, null, null);

        assertThat(detail.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(cancel.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(read(detail).path("error").path("code").asText()).isEqualTo("GENERATION_TASK_NOT_FOUND");
        assertThat(read(cancel).path("error").path("code").asText()).isEqualTo("GENERATION_TASK_NOT_FOUND");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM generation_task WHERE id = ?", String.class, taskId)).isEqualTo("QUEUED");
    }

    @Test
    void syncImageAndAsyncVideoProcessPersistAssets() throws Exception {
        String adminToken = adminToken();
        long syncProviderId = createProvider(adminToken, "SYNC").path("data").path("id").asLong();
        long syncModelId = createModel(adminToken, syncProviderId, "IMAGE", "image-sync")
                .path("data").path("id").asLong();
        long asyncProviderId = createProvider(adminToken, "ASYNC").path("data").path("id").asLong();
        long asyncModelId = createModel(adminToken, asyncProviderId, "VIDEO", "video-async")
                .path("data").path("id").asLong();
        String userToken = registerUser().path("data").path("accessToken").asText();

        long syncTaskId = post(
                "/api/v1/generation-tasks", userToken, Map.of("modelId", syncModelId, "prompt", "sync image"))
                .path("data").path("id").asLong();
        taskProcessor.process(syncTaskId);

        JsonNode syncTask = get("/api/v1/generation-tasks/" + syncTaskId, userToken);
        assertThat(syncTask.path("data").path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(syncTask.path("data").path("assets")).hasSize(1);
        assertThat(syncTask.path("data").path("assets").get(0).path("url").asText())
                .isEqualTo(assetUrl("sync-image.png"));

        long asyncTaskId = post(
                "/api/v1/generation-tasks", userToken, Map.of("modelId", asyncModelId, "prompt", "async video"))
                .path("data").path("id").asLong();
        taskProcessor.process(asyncTaskId);
        assertThat(get("/api/v1/generation-tasks/" + asyncTaskId, userToken)
                .path("data").path("status").asText()).isEqualTo("RUNNING");

        jdbcTemplate.update("UPDATE generation_task SET next_run_at = DATE_SUB(NOW(3), INTERVAL 1 SECOND) WHERE id = ?", asyncTaskId);
        taskProcessor.process(asyncTaskId);
        JsonNode asyncTask = get("/api/v1/generation-tasks/" + asyncTaskId, userToken);
        assertThat(asyncTask.path("data").path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(asyncTask.path("data").path("assets")).hasSize(1);
        assertThat(asyncTask.path("data").path("assets").get(0).path("url").asText())
                .isEqualTo(assetUrl("async-video.mp4"));
        assertThat(syncSubmitCalls.get()).isGreaterThanOrEqualTo(1);
        assertThat(asyncSubmitCalls.get()).isEqualTo(1);
        assertThat(asyncQueryCalls.get()).isEqualTo(1);
    }

    @Test
    void ownerCanCancelQueuedTask() throws Exception {
        String adminToken = adminToken();
        long providerId = createProvider(adminToken, "SYNC").path("data").path("id").asLong();
        long modelId = createModel(adminToken, providerId, "IMAGE", "image-cancel")
                .path("data").path("id").asLong();
        String userToken = registerUser().path("data").path("accessToken").asText();
        long taskId = post(
                "/api/v1/generation-tasks", userToken, Map.of("modelId", modelId, "prompt", "cancel me"))
                .path("data").path("id").asLong();

        JsonNode cancelled = post("/api/v1/generation-tasks/" + taskId + "/cancel", userToken, null);

        assertThat(cancelled.path("data").path("status").asText()).isEqualTo("CANCELLED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM generation_task WHERE id = ?", String.class, taskId)).isEqualTo("CANCELLED");
    }

    @Test
    void concurrentClaimsAllowOnlyOneLeaseAndOldLeaseCannotApplyResult() throws Exception {
        String adminToken = adminToken();
        long providerId = createProvider(adminToken, "SYNC").path("data").path("id").asLong();
        long modelId = createModel(adminToken, providerId, "IMAGE", "image-lease")
                .path("data").path("id").asLong();
        String userToken = registerUser().path("data").path("accessToken").asText();
        long taskId = post(
                "/api/v1/generation-tasks", userToken, Map.of("modelId", modelId, "prompt", "lease me"))
                .path("data").path("id").asLong();

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<GenerationTaskEntity> first = executor.submit(() -> taskProcessor.claim(taskId));
            Future<GenerationTaskEntity> second = executor.submit(() -> taskProcessor.claim(taskId));
            int claimed = (first.get() == null ? 0 : 1) + (second.get() == null ? 0 : 1);
            assertThat(claimed).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }

        GenerationTaskEntity oldLease = taskProcessor.claim(taskId);
        assertThat(oldLease).isNull();
        String oldLeaseOwner = jdbcTemplate.queryForObject(
                "SELECT lease_owner FROM generation_task WHERE id = ?", String.class, taskId);
        assertThat(oldLeaseOwner).isNotBlank();

        jdbcTemplate.update(
                "UPDATE generation_task SET status = 'RUNNING', provider_task_id = 'remote-lease-1', lease_until = DATE_SUB(NOW(3), INTERVAL 1 SECOND) WHERE id = ?",
                taskId);
        GenerationTaskEntity newLease = taskProcessor.claim(taskId);
        assertThat(newLease).isNotNull();
        assertThat(newLease.getLeaseOwner()).isNotEqualTo(oldLeaseOwner);

        GenerationProviderEntity provider = new GenerationProviderEntity();
        provider.setId(providerId);
        provider.setExecutionMode("SYNC");
        taskProcessor.applyResult(
                taskId,
                provider,
                new MediaProviderResult(
                        "SUCCEEDED",
                        "remote-lease-1",
                        "succeeded",
                        null,
                        null,
                        java.util.List.of(new MediaAssetDraft(assetUrl("stale.png"), "image/png", null, null, null)),
                        objectMapper.createObjectNode(),
                        200,
                        baseUrl() + "/sync-image",
                        "{}"),
                oldLeaseOwner);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM generation_task WHERE id = ?", String.class, taskId)).isEqualTo("RUNNING");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT lease_owner FROM generation_task WHERE id = ?", String.class, taskId))
                .isEqualTo(newLease.getLeaseOwner());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM generation_asset WHERE task_id = ?", Integer.class, taskId)).isZero();
    }

    @Test
    void userProviderBlankApiKeyClearsDatabaseCiphertext() throws Exception {
        String userToken = registerUser().path("data").path("accessToken").asText();
        ResponseEntity<String> saved = exchange(
                "/api/v1/generation-providers/me",
                HttpMethod.PUT,
                userToken,
                Map.of(
                        "name", "My Sub2API",
                        "adapterCode", "SUB2API_MEDIA",
                        "platform", "openai",
                        "baseUrl", baseUrl() + "/v1",
                        "authType", "BEARER",
                        "apiKey", "sk-user-secret-123"),
                null);
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        long providerId = read(saved).path("data").path("id").asLong();
        assertThat(read(saved).path("data").path("credentialConfigured").asBoolean()).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT credential_ciphertext FROM generation_provider WHERE id = ?", String.class, providerId))
                .startsWith("enc:v1:");

        ResponseEntity<String> cleared = exchange(
                "/api/v1/generation-providers/me",
                HttpMethod.PUT,
                userToken,
                Map.of(
                        "name", "My Sub2API",
                        "adapterCode", "SUB2API_MEDIA",
                        "platform", "openai",
                        "baseUrl", baseUrl() + "/v1",
                        "authType", "NONE",
                        "apiKey", ""),
                null);
        assertThat(cleared.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(read(cleared).path("data").path("credentialConfigured").asBoolean()).isFalse();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT credential_ciphertext FROM generation_provider WHERE id = ?", String.class, providerId))
                .isNull();
    }

    private String adminToken() throws Exception {
        return post("/api/v1/auth/login", null, Map.of("username", "admin", "password", "test-admin-password"))
                .path("data").path("accessToken").asText();
    }

    private JsonNode registerUser() throws Exception {
        String username = "g" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return TestAccounts.register(rest, objectMapper, redis, username, "generation-user");
    }

    private JsonNode createProvider(String adminToken, String executionMode) throws Exception {
        String code = "provider-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        Map<String, Object> request = executionMode.equals("ASYNC")
                ? Map.ofEntries(
                        Map.entry("code", code),
                        Map.entry("name", code),
                        Map.entry("adapterCode", "GENERIC_HTTP"),
                        Map.entry("status", "ENABLED"),
                        Map.entry("baseUrl", baseUrl()),
                        Map.entry("authType", "NONE"),
                        Map.entry("submitPath", "/async-video/submit"),
                        Map.entry("submitMethod", "POST"),
                        Map.entry("queryPath", "/async-video/jobs/{{providerTaskId}}"),
                        Map.entry("queryMethod", "GET"),
                        Map.entry("executionMode", "ASYNC"),
                        Map.entry("responseMappingJson", asyncMapping()))
                : Map.of(
                        "code", code,
                        "name", code,
                        "adapterCode", "GENERIC_HTTP",
                        "status", "ENABLED",
                        "baseUrl", baseUrl(),
                        "authType", "NONE",
                        "submitPath", "/sync-image",
                        "submitMethod", "POST",
                        "executionMode", "SYNC",
                        "responseMappingJson", syncMapping());
        return post("/api/v1/admin/generation-providers", adminToken, request);
    }

    private JsonNode createModel(String adminToken, long providerId, String mediaType, String code) throws Exception {
        return post(
                "/api/v1/admin/generation-models",
                adminToken,
                Map.of(
                        "providerId", providerId,
                        "code", code + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8),
                        "name", code,
                        "mediaType", mediaType,
                        "status", "ENABLED",
                        "priceFen", 199,
                        "maxPromptLength", 4000));
    }

    private JsonNode post(String path, String token, Object body) throws Exception {
        ResponseEntity<String> response = exchange(path, HttpMethod.POST, token, body, null);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        return read(response);
    }

    private JsonNode get(String path, String token) throws Exception {
        ResponseEntity<String> response = exchange(path, HttpMethod.GET, token, null, null);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        return read(response);
    }

    private ResponseEntity<String> exchange(
            String path, HttpMethod method, String token, Object body, String idempotencyKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        if (idempotencyKey != null) {
            headers.set("Idempotency-Key", idempotencyKey);
        }
        return rest.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }

    private JsonNode read(ResponseEntity<String> response) throws Exception {
        return objectMapper.readTree(response.getBody());
    }

    private static void handleSyncImage(HttpExchange exchange) throws IOException {
        exchange.getRequestBody().readAllBytes();
        syncSubmitCalls.incrementAndGet();
        respond(exchange, 200, "{\"status\":\"succeeded\",\"data\":[{\"url\":\""
                + assetUrl("sync-image.png")
                + "\",\"mimeType\":\"image/png\"}]}");
    }

    private static void handleAsyncSubmit(HttpExchange exchange) throws IOException {
        exchange.getRequestBody().readAllBytes();
        asyncSubmitCalls.incrementAndGet();
        respond(exchange, 200, "{\"id\":\"video-remote-1\",\"state\":\"queued\"}");
    }

    private static void handleAsyncQuery(HttpExchange exchange) throws IOException {
        exchange.getRequestBody().readAllBytes();
        asyncQueryCalls.incrementAndGet();
        respond(exchange, 200, "{\"state\":\"succeeded\",\"data\":[{\"url\":\""
                + assetUrl("async-video.mp4")
                + "\",\"mimeType\":\"video/mp4\"}]}");
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static String baseUrl() {
        return "http://127.0.0.1:" + fakeProvider.getAddress().getPort();
    }

    private static String assetUrl(String name) {
        return baseUrl() + "/assets/" + name;
    }

    private static String syncMapping() {
        return "{\"status\":\"/status\",\"statusMap\":{\"succeeded\":\"SUCCEEDED\"},\"assets\":\"/data\",\"assetUrl\":\"url\",\"assetMimeType\":\"mimeType\"}";
    }

    private static String asyncMapping() {
        return "{\"providerTaskId\":\"/id\",\"status\":\"/state\",\"statusMap\":{\"queued\":\"RUNNING\",\"succeeded\":\"SUCCEEDED\"},\"assets\":\"/data\",\"assetUrl\":\"url\",\"assetMimeType\":\"mimeType\"}";
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
