package com.aidigital.marketplace.generation.application;

import java.time.Duration;
import java.util.List;
import java.util.Map;

public interface GenerationStreamPendingStore {

    GenerationPendingBatch claim(String streamKey, String consumerGroup, String consumerName, String cursor,
            Duration minIdle, int batchSize);

    long redeliveryCount(String streamKey, String consumerGroup, String messageId);

    void acknowledge(String streamKey, String consumerGroup, String messageId);

    record GenerationPendingBatch(String nextCursor, List<GenerationPendingMessage> messages) {}

    record GenerationPendingMessage(String id, Map<String, String> values) {}
}
