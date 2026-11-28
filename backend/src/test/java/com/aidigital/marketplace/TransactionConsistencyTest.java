package com.aidigital.marketplace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.aidigital.marketplace.generation.api.GenerationTaskController;
import com.aidigital.marketplace.generation.api.dto.CreateGenerationTaskRequest;
import com.aidigital.marketplace.generation.api.dto.GenerationTaskView;
import com.aidigital.marketplace.generation.application.GenerationTaskService;
import com.aidigital.marketplace.identity.api.AdminUserController;
import com.aidigital.marketplace.identity.security.AuthUser;
import com.aidigital.marketplace.inventory.application.InventoryService;
import com.aidigital.marketplace.inventory.infrastructure.mapper.InventoryMapper;
import com.aidigital.marketplace.order.application.OrderService;
import com.aidigital.marketplace.shared.application.IdempotencyService;
import com.aidigital.marketplace.shared.web.ApiException;
import com.aidigital.marketplace.wallet.api.dto.WalletCreditRequest;
import com.aidigital.marketplace.wallet.application.WalletService;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Real MySQL regressions. Schemas are unique, retained, and restricted to acceptance-mysql. */
@SpringBootTest
@ActiveProfiles("test")
class TransactionConsistencyTest {
    private static final String SCHEMA = "phase1_tx_" + UUID.randomUUID().toString().replace("-", "");

    private static String url(String schema) {
        String host = System.getenv("MYSQL_HOST");
        boolean ciLocalhost = "true".equalsIgnoreCase(System.getenv("CI"))
                && ("127.0.0.1".equals(host) || "localhost".equals(host));
        if (!"acceptance-mysql".equals(host) && !ciLocalhost) {
            throw new IllegalStateException("TransactionConsistencyTest requires acceptance-mysql");
        }
        String rawPort = System.getenv("MYSQL_PORT");
        String port = rawPort == null || rawPort.isBlank() ? "3306" : rawPort.trim();
        return "jdbc:mysql://" + host + ":" + port + "/" + schema
                + "?createDatabaseIfNotExist=true&allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=Asia/Shanghai";
    }

    private static String credential(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing isolated credential: " + name);
        return value;
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> url(SCHEMA));
        registry.add("spring.datasource.username", () -> credential("MYSQL_ROOT_USER"));
        registry.add("spring.datasource.password", () -> credential("MYSQL_ROOT_PASSWORD"));
        registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET SESSION sql_mode='STRICT_TRANS_TABLES,NO_ENGINE_SUBSTITUTION'");
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired InventoryService inventory;
    @Autowired InventoryMapper inventoryMapper;
    @Autowired WalletService wallet;
    @Autowired IdempotencyService idempotency;
    @Autowired AdminUserController adminUsers;
    @Autowired OrderService orders;
    @Autowired ObjectMapper objectMapper;

    @Test
    void strictMysqlPersistsNeedsCompensationWithoutTruncation() {
        String no = UUID.randomUUID().toString().replace("-", "");
        jdbc.update("INSERT INTO payment(payment_no,order_id,channel,amount_fen,status) VALUES (?,1,'SANDBOX',100,'PENDING')", no);
        jdbc.update("UPDATE payment SET status='NEEDS_COMPENSATION' WHERE payment_no=?", no);
        assertThat(jdbc.queryForObject("SELECT status FROM payment WHERE payment_no=?", String.class, no))
                .isEqualTo("NEEDS_COMPENSATION");
    }

    @Test
    void v23UpgradesV22AndQuarantinesCanonicalAndSaltedAvailableDuplicatesOnly() {
        String schema = "phase1_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        var source = new DriverManagerDataSource(url(schema), credential("MYSQL_ROOT_USER"), credential("MYSQL_ROOT_PASSWORD"));
        Flyway.configure().dataSource(source).target("22").load().migrate();
        var fixture = new JdbcTemplate(source);
        // V13's lowest-id AVAILABLE keeper can coexist with a salted SOLD or LOCKED peer.
        addInventory(fixture, 1, 1, "sold-copy", "AVAILABLE", false, "original remark");
        addInventory(fixture, 2, 1, "sold-copy", "SOLD", true, "sold preserved");
        addInventory(fixture, 3, 1, "locked-copy", "AVAILABLE", false, "r".repeat(255));
        addInventory(fixture, 4, 1, "locked-copy", "LOCKED", true, "locked preserved");
        addInventory(fixture, 5, 1, "salted-available", "AVAILABLE", true, null);
        addInventory(fixture, 6, 1, "canonical-sold", "SOLD", false, "canonical preserved");
        addInventory(fixture, 7, 1, "canonical-sold", "AVAILABLE", true, "salted duplicate");
        addInventory(fixture, 8, 1, "normal", "AVAILABLE", false, "normal preserved");
        addInventory(fixture, 9, 2, "sold-copy", "AVAILABLE", false, "other product preserved");
        var protectedBefore = fixture.queryForList("SELECT * FROM virtual_inventory WHERE id IN (2,4,6,8,9) ORDER BY id");
        Flyway.configure().dataSource(source).load().migrate();
        assertThat(fixture.queryForList("SELECT status FROM virtual_inventory WHERE id IN (1,3,5,7) ORDER BY id", String.class))
                .containsExactly("INVALID", "INVALID", "INVALID", "INVALID");
        assertThat(fixture.queryForList("SELECT * FROM virtual_inventory WHERE id IN (2,4,6,8,9) ORDER BY id"))
                .isEqualTo(protectedBefore);
        assertThat(fixture.queryForList("SELECT remark FROM virtual_inventory WHERE id IN (1,3,5,7)", String.class))
                .allSatisfy(remark -> assertThat(remark).contains("duplicate inventory isolated").hasSizeLessThanOrEqualTo(255));
        assertThat(fixture.queryForObject("SELECT remark FROM virtual_inventory WHERE id=1", String.class)).startsWith("original remark");
        assertThat(fixture.queryForObject("SELECT content_hash FROM virtual_inventory WHERE id=1", String.class))
                .isEqualTo(fixture.queryForObject("SELECT LOWER(SHA2('sold-copy#1',256))", String.class));
        fixture.update("INSERT INTO payment(payment_no,order_id,channel,amount_fen,status) VALUES ('compensation',1,'SANDBOX',100,'NEEDS_COMPENSATION')");
        fixture.update("INSERT INTO wallet_log(wallet_id,user_id,change_fen,balance_before_fen,balance_after_fen,type,idempotency_key) VALUES (1,1,1,0,1,'CREDIT',?)", "k".repeat(128));
    }

    @Test
    void cancellingSaltedLockedInventoryQuarantinesItAndClearsOwnership() {
        long product = product();
        long id = item(product, "cancel-" + UUID.randomUUID(), "AVAILABLE", false);
        var order = orders.create(910001L, product);
        jdbc.update("UPDATE virtual_inventory SET content_hash=LOWER(SHA2(CONCAT(TRIM(content),CHAR(35),id),256)) WHERE id=?", id);
        orders.cancel(order.id(), 910001L, false, "CANCELLED");
        assertReleased(id, "INVALID");
    }

    @ParameterizedTest
    @ValueSource(strings = {"AVAILABLE", "LOCKED", "SOLD"})
    void releasingCanonicalLockDetectsDuplicateContentEvenWhenPeerIsSalted(String peerStatus) {
        long product = product();
        String content = "peer-" + UUID.randomUUID();
        long id = item(product, content, "LOCKED", false);
        item(product, content, peerStatus, true);
        inventory.release(id, 111L);
        assertReleased(id, "INVALID");
    }

    @Test
    void normalReleaseStaysAvailableAndWrongOwnerCannotRelease() {
        long product = product();
        String content = "normal-" + UUID.randomUUID();
        long id = item(product, content, "LOCKED", false);
        item(product(), content, "SOLD", false);
        item(product, content, "INVALID", true);
        assertThat(inventoryMapper.releaseLock(id, 222L)).isZero();
        assertThat(inventory.require(id).getStatus()).isEqualTo("LOCKED");
        inventory.release(id, 111L);
        assertReleased(id, "AVAILABLE");
        assertThat(inventoryMapper.releaseLock(id, 111L)).isZero();
    }

    @Test
    void concurrentDebitsRecordContiguousBalancesDespitePreexistingSnapshots() throws Exception {
        long user = 800000000000000000L + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 100000000L);
        jdbc.update("INSERT INTO wallet(user_id,balance_fen) VALUES (?,1000)", user);
        var bothRead = new CountDownLatch(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var futures = java.util.stream.IntStream.range(0, 2).mapToObj(index -> pool.submit(() -> {
                var tx = new TransactionTemplate(transactionManager);
                tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
                tx.executeWithoutResult(status -> {
                    assertThat(jdbc.queryForObject("SELECT balance_fen FROM wallet WHERE user_id=?", Integer.class, user)).isEqualTo(1000);
                    bothRead.countDown();
                    await(bothRead);
                    wallet.debit(user, 100, "debit-" + index + "-" + UUID.randomUUID().toString().substring(0, 8), "concurrent");
                });
            })).toList();
            for (var future : futures) future.get(15, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT balance_fen FROM wallet WHERE user_id=?", Integer.class, user)).isEqualTo(800);
        var logs = jdbc.queryForList("SELECT balance_before_fen,balance_after_fen,change_fen FROM wallet_log WHERE user_id=? ORDER BY id", user);
        assertThat(logs).containsExactly(
                Map.of("balance_before_fen", 1000, "balance_after_fen", 900, "change_fen", -100),
                Map.of("balance_before_fen", 900, "balance_after_fen", 800, "change_fen", -100));
    }

    @ParameterizedTest
    @ValueSource(strings = {"LOCKED", "SOLD"})
    void invalidationCannotOverwriteAConcurrentLockOrSale(String finalStatus) throws Exception {
        long id = item(product(), "race-" + UUID.randomUUID(), "AVAILABLE", false);
        var pool = Executors.newSingleThreadExecutor();
        try (var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement("UPDATE virtual_inventory SET status=?,order_id=777,locked_at=NOW(3) WHERE id=?")) {
                statement.setString(1, finalStatus);
                statement.setLong(2, id);
                statement.executeUpdate();
            }
            var started = new CountDownLatch(1);
            var future = pool.submit(() -> {
                started.countDown();
                return inventory.invalidate(id);
            });
            await(started);
            // Wait until the real UPDATE is blocked, then let the lock/sale commit first.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            boolean waiting = false;
            while (System.nanoTime() < deadline) {
                waiting = jdbc.queryForObject("SELECT COUNT(*) FROM performance_schema.data_lock_waits w JOIN performance_schema.data_locks l ON l.ENGINE_LOCK_ID=w.REQUESTING_ENGINE_LOCK_ID WHERE l.OBJECT_SCHEMA=? AND l.OBJECT_NAME='virtual_inventory'", Integer.class, SCHEMA) > 0;
                if (waiting) break;
                Thread.sleep(20);
            }
            assertThat(waiting).as("invalidation UPDATE reached the held MySQL row lock").isTrue();
            connection.commit();
            assertThatThrownBy(() -> future.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(ApiException.class)
                    .satisfies(ex -> assertApi((ApiException) ex.getCause(), HttpStatus.CONFLICT, "INVENTORY_NOT_AVAILABLE"));
        } finally {
            pool.shutdownNow();
        }
        assertThat(inventory.require(id).getStatus()).isEqualTo(finalStatus);
        assertThat(inventory.require(id).getOrderId()).isEqualTo(777L);
    }

    @Test
    void invalidationDistinguishesMissingConflictAndSuccess() {
        assertThatThrownBy(() -> inventory.invalidate(Long.MAX_VALUE)).satisfies(ex -> assertApi((ApiException) ex, HttpStatus.NOT_FOUND, "INVENTORY_NOT_FOUND"));
        long id = item(product(), "invalidate-" + UUID.randomUUID(), "AVAILABLE", false);
        assertThat(inventory.invalidate(id).status()).isEqualTo("INVALID");
        assertThatThrownBy(() -> inventory.invalidate(id)).satisfies(ex -> assertApi((ApiException) ex, HttpStatus.CONFLICT, "INVENTORY_NOT_AVAILABLE"));
    }

    @Test
    void largeAdminAndTargetIdsWithUuidAnd128CharacterKeysReplayAndKeepRawAuditKey() {
        var admin = new AuthUser(900000000000000001L, "test", "unused", "test", true, List.of("ADMIN"));
        for (String key : List.of(UUID.randomUUID().toString(), "k".repeat(128))) {
            long target = 700000000000000000L + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 100000000L);
            var first = adminUsers.credit(admin, target, new WalletCreditRequest(100), "  " + key + "  ");
            var replay = adminUsers.credit(admin, target, new WalletCreditRequest(100), key);
            assertThat(replay).isEqualTo(first);
            assertThat(wallet.get(target).balanceFen()).isEqualTo(100);
            assertThat(jdbc.queryForList("SELECT idempotency_key FROM wallet_log WHERE user_id=?", String.class, target)).containsExactly(key);
            assertThat(jdbc.queryForObject("SELECT biz_no FROM wallet_log WHERE user_id=?", String.class, target)).hasSize(32);
        }
    }

    @Test
    void scopesSeparateUserOperationAndTargetAndLongUnscopedKeysReplay() {
        String key = UUID.randomUUID().toString();
        var calls = new AtomicInteger();
        assertThat(idempotency.run(key, "OP", 1L, 2L, "body", Integer.class, calls::incrementAndGet)).isEqualTo(1);
        assertThat(idempotency.run(" " + key + " ", "OP", 1L, 2L, "body", Integer.class, calls::incrementAndGet)).isEqualTo(1);
        assertThat(idempotency.run(key, "OP", 2L, 2L, "body", Integer.class, calls::incrementAndGet)).isEqualTo(2);
        assertThat(idempotency.run(key, "OTHER", 1L, 2L, "body", Integer.class, calls::incrementAndGet)).isEqualTo(3);
        assertThat(idempotency.run(key, "OP", 1L, 3L, "body", Integer.class, calls::incrementAndGet)).isEqualTo(4);
        String longKey = "long-" + key.repeat(3);
        assertThat(idempotency.run(longKey, "body", Integer.class, calls::incrementAndGet)).isEqualTo(5);
        assertThat(idempotency.run(longKey, "body", Integer.class, calls::incrementAndGet)).isEqualTo(5);
        assertThat(jdbc.queryForList("SELECT idempotency_key FROM idempotency_record", String.class)).allMatch(value -> value.matches("[0-9a-f]{64}"));
        assertThatThrownBy(() -> idempotency.run(key, "OP", 1L, 2L, "changed", Integer.class, calls::incrementAndGet))
                .satisfies(ex -> assertApi((ApiException) ex, HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    @Transactional
    void legacyConcatenatedScopeReplaysStoredResultWithoutInvokingSupplier() {
        String key = "old-" + UUID.randomUUID().toString().substring(0, 12);
        var body = Map.of("channel", "WALLET");
        insertLegacyRecord("88:PAY_ORDER:91:" + key, body, "SUCCEEDED", "37");
        var calls = new AtomicInteger();

        Integer result = idempotency.run(key, "PAY_ORDER", 88L, 91L, body, Integer.class, calls::incrementAndGet);

        assertThat(result).isEqualTo(37);
        assertThat(calls).hasValue(0);
    }

    @Test
    @Transactional
    void legacyConcatenatedScopeReplaysOriginalPaddedKey() {
        String rawKey = "  old-" + UUID.randomUUID().toString().substring(0, 12) + "  ";
        var body = Map.of("channel", "WALLET");
        insertLegacyRecord("88:PAY_ORDER:91:" + rawKey, body, "SUCCEEDED", "37");
        var calls = new AtomicInteger();

        assertThat(idempotency.run(rawKey, "PAY_ORDER", 88L, 91L, body, Integer.class, calls::incrementAndGet))
                .isEqualTo(37);
        assertThat(calls).hasValue(0);
    }

    @Test
    @Transactional
    void legacyConcatenatedScopeRejectsChangedRequestWithoutInvokingSupplier() {
        String key = "old-" + UUID.randomUUID().toString().substring(0, 12);
        insertLegacyRecord("88:PAY_ORDER:91:" + key, Map.of("channel", "WALLET"), "SUCCEEDED", "37");
        var calls = new AtomicInteger();

        assertThatThrownBy(() -> idempotency.run(
                        key, "PAY_ORDER", 88L, 91L, Map.of("channel", "SANDBOX"), Integer.class, calls::incrementAndGet))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertApi((ApiException) ex, HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED"));
        assertThat(calls).hasValue(0);
    }

    @Test
    @Transactional
    void legacyConcatenatedScopeReportsInProgressWithoutInvokingSupplier() {
        String key = "old-" + UUID.randomUUID().toString().substring(0, 12);
        var body = Map.of("channel", "WALLET");
        insertLegacyRecord("88:PAY_ORDER:91:" + key, body, "IN_PROGRESS", null);
        var calls = new AtomicInteger();

        assertThatThrownBy(() -> idempotency.run(key, "PAY_ORDER", 88L, 91L, body, Integer.class, calls::incrementAndGet))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertApi((ApiException) ex, HttpStatus.CONFLICT, "IDEMPOTENCY_IN_PROGRESS"));
        assertThat(calls).hasValue(0);
    }

    @Test
    @Transactional
    void generationControllerReplaysPreviousGenerationHashWithoutCreatingTask() throws Exception {
        long userId = 743L;
        String key = "generation-" + UUID.randomUUID();
        var request = new CreateGenerationTaskRequest(19L, "draw", null, Map.of());
        var stored = new GenerationTaskView(
                451L, "GEN-legacy", 19L, "archived model", "IMAGE", "QUEUED", "draw", null,
                100, "PENDING", null, null, List.of(), null, null, null);
        String legacyKey = idempotency.hashBody(List.of("CREATE_GENERATION_TASK", userId, key));
        insertLegacyRecord(legacyKey, request, "SUCCEEDED", objectMapper.writeValueAsString(stored));
        var taskService = org.mockito.Mockito.mock(GenerationTaskService.class);
        var controller = new GenerationTaskController(taskService, idempotency);
        var user = new AuthUser(userId, "user", "unused", "user", true, List.of("USER"));

        assertThat(controller.create(user, request, key).data()).isEqualTo(stored);
        org.mockito.Mockito.verifyNoInteractions(taskService);
    }

    private void insertLegacyRecord(String key, Object body, String status, String response) {
        jdbc.update("INSERT INTO idempotency_record(idempotency_key,request_hash,status,response_body) VALUES (?,?,?,?)",
                key, idempotency.hashBody(body), status, response);
    }

    private static void assertApi(ApiException ex, HttpStatus status, String code) {
        assertThat(ex.getStatus()).isEqualTo(status);
        assertThat(ex.getCode()).isEqualTo(code);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("concurrent operation did not arrive");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError(ex);
        }
    }

    private long product() {
        jdbc.update("INSERT INTO product(category_id,name,price_fen,delivery_type,status) VALUES (1,?,100,'LICENSE','ON_SALE')", UUID.randomUUID().toString());
        return jdbc.queryForObject("SELECT MAX(id) FROM product", Long.class);
    }

    private long item(long product, String content, String status, boolean salted) {
        long id = jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM virtual_inventory", Long.class);
        addInventory(jdbc, id, product, content, status, salted, "fixture");
        return id;
    }

    private static void addInventory(JdbcTemplate db, long id, long product, String content, String status, boolean salted, String remark) {
        db.update("INSERT INTO virtual_inventory(id,product_id,content,content_hash,status,order_id,locked_at,remark) VALUES (?,?,?,LOWER(SHA2(?,256)),?,111,NOW(3),?)",
                id, product, content, salted ? content.trim() + "#" + id : content.trim(), status, remark);
    }

    private void assertReleased(long id, String status) {
        var row = inventory.require(id);
        assertThat(row.getStatus()).isEqualTo(status);
        assertThat(row.getOrderId()).isNull();
        assertThat(row.getLockedAt()).isNull();
        assertThat(row.getUpdatedAt()).isNotNull();
    }
}
