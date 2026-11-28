package com.aidigital.marketplace.generation.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.connection.stream.StreamRecords;

class LettuceGenerationStreamPendingStoreIntegrationTest {

    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate redis;
    private LettuceGenerationStreamPendingStore store;
    private String streamKey;
    private String group;

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue("true".equalsIgnoreCase(System.getenv("GENERATION_REDIS_INTEGRATION")),
                "Set GENERATION_REDIS_INTEGRATION=true to run the real Redis Stream integration test");
        String host = env("REDIS_HOST", "localhost");
        int port = Integer.parseInt(env("REDIS_PORT", "6379"));
        connectionFactory = new LettuceConnectionFactory(host, port);
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);
        redis.afterPropertiesSet();
        store = new LettuceGenerationStreamPendingStore(redis);
        streamKey = "generation:integration:" + UUID.randomUUID();
        group = "generation-integration:" + UUID.randomUUID();
    }

    @AfterEach
    void tearDown() {
        if (redis != null && streamKey != null) {
            redis.delete(streamKey);
        }
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @Test
    void xautoclaimReadsPendingMessagesAndXpendingReportsRedelivery() {
        MapRecord<String, String, String> record = StreamRecords.mapBacked(Map.of("taskId", "42"))
                .withStreamKey(streamKey);
        String messageId = redis.opsForStream().add(record).getValue();
        redis.opsForStream().createGroup(streamKey, ReadOffset.from("0-0"), group);

        var consumed = redis.opsForStream().read(
                Consumer.from(group, "original"),
                StreamReadOptions.empty().count(1),
                StreamOffset.create(streamKey, ReadOffset.lastConsumed()));
        assertThat(consumed).hasSize(1);
        assertThat(consumed.get(0).getId().getValue()).isEqualTo(messageId);

        GenerationStreamPendingStore.GenerationPendingBatch claimed = store.claim(
                streamKey, group, "reclaimer", "0-0", Duration.ZERO, 10);

        assertThat(claimed.messages()).singleElement().satisfies(message -> {
            assertThat(message.id()).isEqualTo(messageId);
            assertThat(message.values()).containsEntry("taskId", "42");
        });
        assertThat(store.redeliveryCount(streamKey, group, messageId)).isGreaterThanOrEqualTo(1);

        store.acknowledge(streamKey, group, messageId);
        assertThat(store.redeliveryCount(streamKey, group, messageId)).isZero();
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
