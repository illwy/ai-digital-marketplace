package com.aidigital.marketplace.generation.application;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.aidigital.marketplace.generation.config.GenerationProperties;

@Component
@Primary
public class RedisStreamGenerationTaskQueue implements GenerationTaskQueue {

    private static final Logger log = LoggerFactory.getLogger(RedisStreamGenerationTaskQueue.class);

    private final StringRedisTemplate redis;
    private final GenerationProperties properties;

    public RedisStreamGenerationTaskQueue(StringRedisTemplate redis, GenerationProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    @Override
    public void enqueue(long taskId, String taskNo) {
        MapRecord<String, String, String> record = StreamRecords.mapBacked(Map.of(
                        "taskId", String.valueOf(taskId),
                        "taskNo", taskNo))
                .withStreamKey(properties.getStreamKey());
        try {
            redis.opsForStream().add(record);
        } catch (RuntimeException ex) {
            log.error("Failed to publish generation task {} to Redis stream {}", taskId, properties.getStreamKey(), ex);
            throw ex;
        }
    }
}

