package com.aidigital.marketplace.generation.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.aidigital.marketplace.generation.config.GenerationProperties;

@ExtendWith(MockitoExtension.class)
class GenerationStreamReclaimerTest {

    @Mock
    private GenerationStreamPendingStore pendingStore;
    @Mock
    private GenerationTaskProcessor processor;

    private GenerationProperties properties;
    private GenerationStreamReclaimer reclaimer;

    @BeforeEach
    void setUp() {
        properties = new GenerationProperties();
        properties.setWorkerEnabled(true);
        properties.setReclaimEnabled(true);
        properties.setStreamKey("generation:tasks");
        properties.setConsumerGroup("generation-workers");
        properties.setConsumerName("worker-1");
        reclaimer = new GenerationStreamReclaimer(pendingStore, properties, processor);
    }

    @Test
    void disabledWorkerDoesNotClaim() {
        properties.setReclaimEnabled(false);

        reclaimer.reclaim();

        verify(pendingStore, never()).claim(any(), any(), any(), any(), any(), eq(16));
    }

    @Test
    void normalMessageIsProcessedAndAcknowledged() {
        when(pendingStore.claim(any(), any(), any(), eq("0-0"), any(), eq(16)))
                .thenReturn(batch(message("1-0", Map.of("taskId", "42")), "0-0"));
        when(pendingStore.redeliveryCount("generation:tasks", "generation-workers", "1-0"))
                .thenReturn(1L);

        reclaimer.reclaimOneBatch();

        verify(processor).process(42L);
        verify(pendingStore).acknowledge("generation:tasks", "generation-workers", "1-0");
    }

    @Test
    void invalidTaskMessageIsAcknowledgedWithoutProcessing() {
        when(pendingStore.claim(any(), any(), any(), eq("0-0"), any(), eq(16)))
                .thenReturn(batch(message("1-0", Map.of("taskId", "bad")), "0-0"));

        reclaimer.reclaimOneBatch();

        verify(processor, never()).process(any(Long.class));
        verify(pendingStore).acknowledge("generation:tasks", "generation-workers", "1-0");
    }

    @Test
    void messageOverDeliveryLimitIsAcknowledgedWithoutProcessing() {
        when(pendingStore.claim(any(), any(), any(), eq("0-0"), any(), eq(16)))
                .thenReturn(batch(message("1-0", Map.of("taskId", "42")), "0-0"));
        when(pendingStore.redeliveryCount("generation:tasks", "generation-workers", "1-0"))
                .thenReturn(6L);

        reclaimer.reclaimOneBatch();

        verify(processor, never()).process(any(Long.class));
        verify(pendingStore).acknowledge("generation:tasks", "generation-workers", "1-0");
    }

    @Test
    void processingFailureLeavesMessagePending() {
        when(pendingStore.claim(any(), any(), any(), eq("0-0"), any(), eq(16)))
                .thenReturn(batch(message("1-0", Map.of("taskId", "42")), "0-0"));
        when(pendingStore.redeliveryCount("generation:tasks", "generation-workers", "1-0"))
                .thenReturn(1L);
        doThrow(new IllegalStateException("processor failed")).when(processor).process(42L);

        reclaimer.reclaimOneBatch();

        verify(processor).process(42L);
        verify(pendingStore, never()).acknowledge(any(), any(), any());
    }

    private static GenerationStreamPendingStore.GenerationPendingBatch batch(
            GenerationStreamPendingStore.GenerationPendingMessage message, String nextCursor) {
        return new GenerationStreamPendingStore.GenerationPendingBatch(nextCursor, List.of(message));
    }

    private static GenerationStreamPendingStore.GenerationPendingMessage message(
            String id, Map<String, String> values) {
        return new GenerationStreamPendingStore.GenerationPendingMessage(id, values);
    }
}
