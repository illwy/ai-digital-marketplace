package com.aidigital.marketplace.generation.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.generation")
public class GenerationProperties {

    private boolean workerEnabled;
    private String streamKey = "generation:tasks";
    private String consumerGroup = "generation-workers";
    private String consumerName = "api-1";
    private boolean httpsOnly = true;
    private boolean allowPrivateAddresses;
    private int httpTimeoutMs = 30000;
    private int maxRawJsonChars = 32768;
    private int maxMediaResponseChars = 29360128;
    private int leaseTimeoutSeconds = 180;
    private boolean reclaimEnabled;
    private long reclaimIntervalMs = 15000;
    private long reclaimMinIdleMs = 60000;
    private int reclaimBatchSize = 16;
    private int maxDeliveries = 5;
    private String publicAssetBaseUrl = "";

    public boolean isWorkerEnabled() { return workerEnabled; }
    public void setWorkerEnabled(boolean workerEnabled) { this.workerEnabled = workerEnabled; }
    public String getStreamKey() { return streamKey; }
    public void setStreamKey(String streamKey) { this.streamKey = streamKey; }
    public String getConsumerGroup() { return consumerGroup; }
    public void setConsumerGroup(String consumerGroup) { this.consumerGroup = consumerGroup; }
    public String getConsumerName() { return consumerName; }
    public void setConsumerName(String consumerName) { this.consumerName = consumerName; }
    public boolean isHttpsOnly() { return httpsOnly; }
    public void setHttpsOnly(boolean httpsOnly) { this.httpsOnly = httpsOnly; }
    public boolean isAllowPrivateAddresses() { return allowPrivateAddresses; }
    public void setAllowPrivateAddresses(boolean allowPrivateAddresses) { this.allowPrivateAddresses = allowPrivateAddresses; }
    public int getHttpTimeoutMs() { return httpTimeoutMs; }
    public void setHttpTimeoutMs(int httpTimeoutMs) { this.httpTimeoutMs = httpTimeoutMs; }
    public int getMaxRawJsonChars() { return maxRawJsonChars; }
    public void setMaxRawJsonChars(int maxRawJsonChars) { this.maxRawJsonChars = maxRawJsonChars; }
    public int getMaxMediaResponseChars() { return maxMediaResponseChars; }
    public void setMaxMediaResponseChars(int maxMediaResponseChars) { this.maxMediaResponseChars = maxMediaResponseChars; }
    public int getLeaseTimeoutSeconds() { return leaseTimeoutSeconds; }
    public void setLeaseTimeoutSeconds(int leaseTimeoutSeconds) { this.leaseTimeoutSeconds = leaseTimeoutSeconds; }
    public boolean isReclaimEnabled() { return reclaimEnabled; }
    public void setReclaimEnabled(boolean reclaimEnabled) { this.reclaimEnabled = reclaimEnabled; }
    public long getReclaimIntervalMs() { return reclaimIntervalMs; }
    public void setReclaimIntervalMs(long reclaimIntervalMs) { this.reclaimIntervalMs = reclaimIntervalMs; }
    public long getReclaimMinIdleMs() { return reclaimMinIdleMs; }
    public void setReclaimMinIdleMs(long reclaimMinIdleMs) { this.reclaimMinIdleMs = reclaimMinIdleMs; }
    public int getReclaimBatchSize() { return reclaimBatchSize; }
    public void setReclaimBatchSize(int reclaimBatchSize) { this.reclaimBatchSize = reclaimBatchSize; }
    public int getMaxDeliveries() { return maxDeliveries; }
    public void setMaxDeliveries(int maxDeliveries) { this.maxDeliveries = maxDeliveries; }
    public String getPublicAssetBaseUrl() { return publicAssetBaseUrl; }
    public void setPublicAssetBaseUrl(String publicAssetBaseUrl) { this.publicAssetBaseUrl = publicAssetBaseUrl; }
}
