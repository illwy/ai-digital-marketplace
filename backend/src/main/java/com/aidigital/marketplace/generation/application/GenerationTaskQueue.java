package com.aidigital.marketplace.generation.application;

public interface GenerationTaskQueue {

    void enqueue(long taskId, String taskNo);
}

