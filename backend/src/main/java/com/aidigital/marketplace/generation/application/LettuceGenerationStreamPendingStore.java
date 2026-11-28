package com.aidigital.marketplace.generation.application;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import io.lettuce.core.Consumer;
import io.lettuce.core.Limit;
import io.lettuce.core.Range;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.StreamMessage;
import io.lettuce.core.XAutoClaimArgs;
import io.lettuce.core.api.async.RedisStreamAsyncCommands;
import io.lettuce.core.models.stream.ClaimedMessages;
import io.lettuce.core.models.stream.PendingMessage;

@Component
public class LettuceGenerationStreamPendingStore implements GenerationStreamPendingStore {

    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(5);

    private final StringRedisTemplate redis;

    public LettuceGenerationStreamPendingStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public GenerationPendingBatch claim(String streamKey, String consumerGroup, String consumerName, String cursor,
            Duration minIdle, int batchSize) {
        return redis.execute((RedisConnection connection) -> {
            RedisStreamAsyncCommands<byte[], byte[]> commands = commands(connection);
            XAutoClaimArgs<byte[]> args = new XAutoClaimArgs<byte[]>()
                    .consumer(Consumer.from(bytes(consumerGroup), bytes(consumerName)))
                    .minIdleTime(minIdle)
                    .count(batchSize)
                    .startId(cursor);
            ClaimedMessages<byte[], byte[]> claimed = await(commands.xautoclaim(bytes(streamKey), args));
            List<GenerationPendingMessage> messages = claimed.getMessages().stream()
                    .map(this::toMessage)
                    .toList();
            return new GenerationPendingBatch(claimed.getId(), messages);
        });
    }

    @Override
    public long redeliveryCount(String streamKey, String consumerGroup, String messageId) {
        return redis.execute((RedisConnection connection) -> {
            RedisStreamAsyncCommands<byte[], byte[]> commands = commands(connection);
            List<PendingMessage> pending = await(commands.xpending(bytes(streamKey), bytes(consumerGroup),
                    Range.create(messageId, messageId), Limit.from(1)));
            return pending.isEmpty() ? 0L : pending.get(0).getRedeliveryCount();
        });
    }

    @Override
    public void acknowledge(String streamKey, String consumerGroup, String messageId) {
        redis.execute((RedisConnection connection) -> {
            RedisStreamAsyncCommands<byte[], byte[]> commands = commands(connection);
            await(commands.xack(bytes(streamKey), bytes(consumerGroup), messageId));
            return null;
        });
    }

    @SuppressWarnings("unchecked")
    private RedisStreamAsyncCommands<byte[], byte[]> commands(RedisConnection connection) {
        Object nativeConnection = connection.getNativeConnection();
        if (!(nativeConnection instanceof RedisStreamAsyncCommands<?, ?>)) {
            throw new IllegalStateException("Redis native connection does not expose stream commands");
        }
        return (RedisStreamAsyncCommands<byte[], byte[]>) nativeConnection;
    }

    private GenerationPendingMessage toMessage(StreamMessage<byte[], byte[]> message) {
        Map<String, String> values = message.getBody().entrySet().stream()
                .collect(Collectors.toMap(entry -> text(entry.getKey()), entry -> text(entry.getValue()), (left, right) -> right));
        return new GenerationPendingMessage(message.getId(), values);
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static String text(byte[] value) {
        return new String(value, StandardCharsets.UTF_8);
    }

    private static <T> T await(RedisFuture<T> future) {
        try {
            return future.get(COMMAND_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Redis stream command failed", ex);
        }
    }
}
