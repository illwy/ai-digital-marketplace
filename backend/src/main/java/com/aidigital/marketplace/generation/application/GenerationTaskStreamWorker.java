package com.aidigital.marketplace.generation.application;

import java.time.Duration;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.aidigital.marketplace.generation.config.GenerationProperties;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;

/**
 * Redis Stream consumer + DB fallback poller.
 * TODO: extract to a dedicated worker process before multi-instance scale-out.
 */
@Component
public class GenerationTaskStreamWorker {

    private static final Logger log = LoggerFactory.getLogger(GenerationTaskStreamWorker.class);

    private final StringRedisTemplate redis;
    private final GenerationProperties properties;
    private final GenerationTaskProcessor processor;
    private volatile boolean groupReady;

    public GenerationTaskStreamWorker(
            StringRedisTemplate redis, GenerationProperties properties, GenerationTaskProcessor processor) {
        this.redis = redis;
        this.properties = properties;
        this.processor = processor;
    }

    @Scheduled(fixedDelayString = "${app.generation.poll-interval-ms:3000}")
    public void poll() {
        if (!properties.isWorkerEnabled()) {
            return;
        }
        consumeStream();
        pollDueTasks();
    }

    public void consumeStream() {
        try {
            ensureGroup();
            List<MapRecord<String, Object, Object>> records = redis.opsForStream().read(
                    Consumer.from(properties.getConsumerGroup(), properties.getConsumerName()),
                    StreamReadOptions.empty().count(8).block(Duration.ofMillis(200)),
                    StreamOffset.create(properties.getStreamKey(), ReadOffset.lastConsumed()));
            if (records == null) {
                return;
            }
            for (MapRecord<String, Object, Object> record : records) {
                Object rawId = record.getValue().get("taskId");
                if (rawId == null) {
                    redis.opsForStream().acknowledge(properties.getStreamKey(), properties.getConsumerGroup(), record.getId());
                    continue;
                }
                processor.process(Long.parseLong(String.valueOf(rawId)));
                redis.opsForStream().acknowledge(properties.getStreamKey(), properties.getConsumerGroup(), record.getId());
            }
        } catch (RuntimeException ex) {
            log.error("Generation Redis stream consume failed", ex);
        }
    }

    public void pollDueTasks() {
        List<GenerationTaskEntity> due = processor.dueTasks(20);
        for (GenerationTaskEntity task : due) {
            processor.process(task.getId());
        }
    }

    private void ensureGroup() {
        if (groupReady) {
            return;
        }
        try {
            redis.opsForStream().createGroup(properties.getStreamKey(), ReadOffset.from("0-0"), properties.getConsumerGroup());
            groupReady = true;
        } catch (RuntimeException ex) {
            if (isBusyGroup(ex)) {
                groupReady = true;
                return;
            }
            throw ex;
        }
    }

    static boolean isBusyGroup(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < 16; depth++) {
            String message = current.getMessage();
            if (message != null && message.contains("BUSYGROUP")) {
                return true;
            }
            Throwable next = current.getCause();
            if (next == current) {
                break;
            }
            current = next;
        }
        return false;
    }
}
