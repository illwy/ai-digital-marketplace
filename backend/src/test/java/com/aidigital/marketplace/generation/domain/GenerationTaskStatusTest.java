package com.aidigital.marketplace.generation.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class GenerationTaskStatusTest {

    @Test
    void queuedCanDispatchCancelOrFail() {
        assertThat(GenerationTaskStatus.canTransition("QUEUED", "DISPATCHING")).isTrue();
        assertThat(GenerationTaskStatus.canTransition("QUEUED", "CANCELLED")).isTrue();
        assertThat(GenerationTaskStatus.canTransition("QUEUED", "FAILED")).isTrue();
        assertThat(GenerationTaskStatus.canTransition("QUEUED", "SUCCEEDED")).isFalse();
    }

    @Test
    void dispatchingCanRunSucceedFailOrCancel() {
        assertThat(GenerationTaskStatus.canTransition("DISPATCHING", "RUNNING")).isTrue();
        assertThat(GenerationTaskStatus.canTransition("DISPATCHING", "SUCCEEDED")).isTrue();
        assertThat(GenerationTaskStatus.canTransition("DISPATCHING", "FAILED")).isTrue();
        assertThat(GenerationTaskStatus.canTransition("DISPATCHING", "CANCELLED")).isTrue();
        assertThat(GenerationTaskStatus.canTransition("DISPATCHING", "QUEUED")).isFalse();
    }

    @Test
    void runningCanFinishOrCancel() {
        assertThat(GenerationTaskStatus.canTransition("RUNNING", "SUCCEEDED")).isTrue();
        assertThat(GenerationTaskStatus.canTransition("RUNNING", "FAILED")).isTrue();
        assertThat(GenerationTaskStatus.canTransition("RUNNING", "CANCELLED")).isTrue();
        assertThat(GenerationTaskStatus.canTransition("RUNNING", "QUEUED")).isFalse();
    }

    @Test
    void terminalStatesAreFrozen() {
        assertThat(GenerationTaskStatus.isTerminal("SUCCEEDED")).isTrue();
        assertThat(GenerationTaskStatus.isTerminal("FAILED")).isTrue();
        assertThat(GenerationTaskStatus.isTerminal("CANCELLED")).isTrue();
        assertThat(GenerationTaskStatus.canTransition("SUCCEEDED", "FAILED")).isFalse();
        assertThat(GenerationTaskStatus.canTransition("FAILED", "QUEUED")).isFalse();
        assertThat(GenerationTaskStatus.canTransition("CANCELLED", "RUNNING")).isFalse();
        assertThat(GenerationTaskStatus.isCancellable("QUEUED")).isTrue();
        assertThat(GenerationTaskStatus.isCancellable("SUCCEEDED")).isFalse();
    }
}

