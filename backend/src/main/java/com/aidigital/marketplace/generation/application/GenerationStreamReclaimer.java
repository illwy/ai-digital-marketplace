package com.aidigital.marketplace.generation.application;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.aidigital.marketplace.generation.config.GenerationProperties;

@Component
public class GenerationStreamReclaimer {

    private static final Logger log = LoggerFactory.getLogger(GenerationStreamReclaimer.class);
    private static final String FIRST_CURSOR = "0-0";

    private final GenerationStreamPendingStore pendingStore;
    private final GenerationProperties properties;
    private final GenerationTaskProcessor processor;
    private final Object reclaimLock = new Object();
    private String cursor = FIRST_CURSOR;

    public GenerationStreamReclaimer(GenerationStreamPendingStore pendingStore, GenerationProperties properties,
            GenerationTaskProcessor processor) {
        this.pendingStore = pendingStore;
        this.properties = properties;
        this.processor = processor;
    }

    @Scheduled(fixedDelayString = "${app.generation.reclaim-interval-ms:15000}")
    public void reclaim() {
        if (!properties.isWorkerEnabled() || !properties.isReclaimEnabled()) {
            return;
        }
        synchronized (reclaimLock) {
            reclaimOneBatch();
        }
    }

    void reclaimOneBatch() {
        GenerationStreamPendingStore.GenerationPendingBatch batch;
        try {
            batch = pendingStore.claim(properties.getStreamKey(), properties.getConsumerGroup(),
                    properties.getConsumerName(), cursor, Duration.ofMillis(properties.getReclaimMinIdleMs()),
                    properties.getReclaimBatchSize());
        } catch (RuntimeException ex) {
            log.error("Generation pending reclaim claim failed streamKey={} consumerGroup={} cursor={}",
                    properties.getStreamKey(), properties.getConsumerGroup(), cursor, ex);
            return;
        }
        cursor = normalizeCursor(batch.nextCursor());
        for (GenerationStreamPendingStore.GenerationPendingMessage message : batch.messages()) {
            processMessage(message);
        }
    }

    private void processMessage(GenerationStreamPendingStore.GenerationPendingMessage message) {
        String rawTaskId = message.values().get("taskId");
        if (rawTaskId == null || rawTaskId.isBlank()) {
            acknowledgePoison(message.id(), "TASK_ID_MISSING", null);
            return;
        }
        long taskId;
        try {
            taskId = Long.parseLong(rawTaskId);
        } catch (NumberFormatException ex) {
            acknowledgePoison(message.id(), "TASK_ID_INVALID", rawTaskId);
            return;
        }
        try {
            long deliveries = pendingStore.redeliveryCount(properties.getStreamKey(), properties.getConsumerGroup(), message.id());
            if (deliveries > properties.getMaxDeliveries()) {
                acknowledgePoison(message.id(), "MAX_DELIVERIES_EXCEEDED", deliveries);
                return;
            }
            processor.process(taskId);
            pendingStore.acknowledge(properties.getStreamKey(), properties.getConsumerGroup(), message.id());
        } catch (RuntimeException ex) {
            log.error("Generation pending message processing failed streamKey={} consumerGroup={} messageId={} taskId={} action=leave_pending",
                    properties.getStreamKey(), properties.getConsumerGroup(), message.id(), taskId, ex);
        }
    }

    private void acknowledgePoison(String messageId, String reason, Object detail) {
        try {
            pendingStore.acknowledge(properties.getStreamKey(), properties.getConsumerGroup(), messageId);
            log.warn("Generation pending message acknowledged as poison streamKey={} consumerGroup={} messageId={} reason={} detail={}",
                    properties.getStreamKey(), properties.getConsumerGroup(), messageId, reason, detail);
        } catch (RuntimeException ex) {
            log.error("Generation poison message acknowledge failed streamKey={} consumerGroup={} messageId={} reason={}",
                    properties.getStreamKey(), properties.getConsumerGroup(), messageId, reason, ex);
        }
    }

    private static String normalizeCursor(String nextCursor) {
        return nextCursor == null || nextCursor.isBlank() ? FIRST_CURSOR : nextCursor;
    }
}
