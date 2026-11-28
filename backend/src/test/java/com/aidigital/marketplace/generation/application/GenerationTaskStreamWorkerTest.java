package com.aidigital.marketplace.generation.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.aidigital.marketplace.generation.config.GenerationProperties;

import io.lettuce.core.RedisBusyException;

class GenerationTaskStreamWorkerTest {

    private StringRedisTemplate redis;
    private StreamOperations<String, Object, Object> streamOps;
    private GenerationProperties properties;
    private GenerationTaskStreamWorker worker;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        streamOps = mock(StreamOperations.class);
        when(redis.opsForStream()).thenReturn(streamOps);
        properties = new GenerationProperties();
        properties.setStreamKey("generation:tasks");
        properties.setConsumerGroup("generation-workers");
        properties.setConsumerName("api-1");
        worker = new GenerationTaskStreamWorker(redis, properties, mock(GenerationTaskProcessor.class));
    }

    @Test
    void existingGroupInCauseIsAcceptedAndNotRecreated() {
        doThrow(new RedisSystemException(
                "Error in execution",
                new RedisBusyException("BUSYGROUP Consumer Group name already exists")))
                .when(streamOps)
                .createGroup(eq("generation:tasks"), any(ReadOffset.class), eq("generation-workers"));

        worker.consumeStream();
        worker.consumeStream();

        verify(streamOps, times(1)).createGroup(eq("generation:tasks"), any(ReadOffset.class), eq("generation-workers"));
        verify(streamOps, times(2)).read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset.class));
    }

    @Test
    void unrelatedCreateGroupFailureIsNotTreatedAsReady() {
        doThrow(new RedisSystemException("Error in execution", new RuntimeException("LOADING Redis is loading")))
                .when(streamOps)
                .createGroup(eq("generation:tasks"), any(ReadOffset.class), eq("generation-workers"));

        worker.consumeStream();
        worker.consumeStream();

        verify(streamOps, times(2)).createGroup(eq("generation:tasks"), any(ReadOffset.class), eq("generation-workers"));
        verify(streamOps, times(0)).read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset.class));
    }
}
