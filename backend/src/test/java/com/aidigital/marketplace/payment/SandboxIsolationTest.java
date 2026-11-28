package com.aidigital.marketplace.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.aidigital.marketplace.TestAccounts;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SandboxIsolationTest {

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
        registry.add("app.payment.sandbox-enabled", () -> "false");
        registry.add("app.wallet.sandbox-credits-enabled", () -> "false");
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void regularUserCannotBypassUiForFreeDelivery() throws Exception {
        String username = "s" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        JsonNode buyer = TestAccounts.register(rest, objectMapper, redis, username, "buyer");
        String buyerToken = buyer.path("data").path("accessToken").asText();

        JsonNode admin =
                post("/api/v1/auth/login", null, Map.of("username", "admin", "password", "test-admin-password"));
        String adminToken = admin.path("data").path("accessToken").asText();

        JsonNode category = post(
                "/api/v1/admin/categories",
                adminToken,
                Map.of("name", "隔离分类", "sortOrder", 1, "status", "ENABLED"));
        long categoryId = category.path("data").path("id").asLong();
        JsonNode product = post(
                "/api/v1/admin/products",
                adminToken,
                Map.of(
                        "categoryId",
                        categoryId,
                        "name",
                        "隔离激活码",
                        "description",
                        "isolation",
                        "priceFen",
                        100,
                        "deliveryType",
                        "LICENSE",
                        "status",
                        "ON_SALE"));
        long productId = product.path("data").path("id").asLong();
        post(
                "/api/v1/admin/inventory-items",
                adminToken,
                Map.of("productId", productId, "contents", List.of("ISO-KEY-1"), "remark", "it"));

        JsonNode channels = get("/api/v1/payments/channels", buyerToken);
        assertThat(channels.path("data").path("sandboxEnabled").asBoolean()).isFalse();
        assertThat(channels.path("data").path("walletEnabled").asBoolean()).isTrue();

        JsonNode order = post("/api/v1/orders", buyerToken, Map.of("productId", productId));
        long orderId = order.path("data").path("id").asLong();
        assertThat(order.path("data").path("payStatus").asText()).isEqualTo("PENDING");

        ResponseEntity<String> sandboxPay =
                exchange("/api/v1/orders/" + orderId + "/payments", HttpMethod.POST, buyerToken, Map.of("channel", "SANDBOX"));
        assertThat(sandboxPay.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(read(sandboxPay).path("error").path("code").asText()).isEqualTo("SANDBOX_DISABLED");

        ResponseEntity<String> sandboxCredit =
                exchange("/api/v1/wallet/sandbox-credits", HttpMethod.POST, buyerToken, Map.of("amountFen", 1000));
        assertThat(sandboxCredit.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(read(sandboxCredit).path("error").path("code").asText()).isEqualTo("SANDBOX_CREDITS_DISABLED");

        assertThat(get("/api/v1/wallet", buyerToken).path("data").path("balanceFen").asInt()).isZero();

        ResponseEntity<String> walletPay =
                exchange("/api/v1/orders/" + orderId + "/payments", HttpMethod.POST, buyerToken, Map.of("channel", "WALLET"));
        assertThat(walletPay.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(read(walletPay).path("error").path("code").asText()).isEqualTo("WALLET_INSUFFICIENT");

        JsonNode unpaid = get("/api/v1/orders/" + orderId, buyerToken);
        assertThat(unpaid.path("data").path("payStatus").asText()).isEqualTo("PENDING");
        assertThat(unpaid.path("data").path("deliveryStatus").asText()).isEqualTo("WAITING");
        assertThat(get("/api/v1/products/" + productId, null).path("data").path("availableCount").asLong())
                .isZero();
        assertThat(get("/api/v1/deliveries", buyerToken).path("data")).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT status FROM virtual_inventory WHERE product_id = ?",
                        String.class,
                        productId))
                .isEqualTo("LOCKED");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM payment WHERE order_id = ? AND status = 'SUCCESS'",
                        Integer.class,
                        orderId))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM delivery_record WHERE order_id = ?", Integer.class, orderId))
                .isZero();
    }

    private JsonNode post(String path, String token, Object body) throws Exception {
        ResponseEntity<String> response = exchange(path, HttpMethod.POST, token, body);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        return read(response);
    }

    private JsonNode get(String path, String token) throws Exception {
        ResponseEntity<String> response = exchange(path, HttpMethod.GET, token, null);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        return read(response);
    }

    private ResponseEntity<String> exchange(String path, HttpMethod method, String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return rest.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }

    private JsonNode read(ResponseEntity<String> response) throws Exception {
        return objectMapper.readTree(response.getBody());
    }
}
