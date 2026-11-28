package com.aidigital.marketplace.generation.config;

import jakarta.annotation.PostConstruct;

import org.springframework.stereotype.Component;

/**
 * Fails startup when pending reclaim is enabled with non-positive limits.
 * Defaults stay valid so the feature can remain off without extra config.
 */
@Component
public class GenerationReclaimSettings {

    private final GenerationProperties properties;

    public GenerationReclaimSettings(GenerationProperties properties) {
        this.properties = properties;
    }

    @PostConstruct
    public void validate() {
        if (properties.getReclaimIntervalMs() <= 0) {
            throw new IllegalStateException("app.generation.reclaim-interval-ms must be positive");
        }
        if (properties.getReclaimMinIdleMs() <= 0) {
            throw new IllegalStateException("app.generation.reclaim-min-idle-ms must be positive");
        }
        if (properties.getReclaimBatchSize() <= 0) {
            throw new IllegalStateException("app.generation.reclaim-batch-size must be positive");
        }
        if (properties.getMaxDeliveries() <= 0) {
            throw new IllegalStateException("app.generation.max-deliveries must be positive");
        }
    }
}
