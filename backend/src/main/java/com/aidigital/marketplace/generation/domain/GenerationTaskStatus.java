package com.aidigital.marketplace.generation.domain;

import java.util.Set;

public enum GenerationTaskStatus {
    QUEUED,
    DISPATCHING,
    RUNNING,
    SUCCEEDED,
    FAILED,
    CANCELLED;

    private static final Set<String> TERMINAL = Set.of(SUCCEEDED.name(), FAILED.name(), CANCELLED.name());
    private static final Set<String> CANCELLABLE = Set.of(QUEUED.name(), DISPATCHING.name(), RUNNING.name());

    public static boolean isTerminal(String status) {
        return status != null && TERMINAL.contains(status);
    }

    public static boolean isCancellable(String status) {
        return status != null && CANCELLABLE.contains(status);
    }

    public static boolean canTransition(String from, String to) {
        if (from == null || to == null || from.equals(to)) {
            return false;
        }
        return switch (from) {
            case "QUEUED" -> Set.of("DISPATCHING", "CANCELLED", "FAILED").contains(to);
            case "DISPATCHING" -> Set.of("RUNNING", "SUCCEEDED", "FAILED", "CANCELLED").contains(to);
            case "RUNNING" -> Set.of("SUCCEEDED", "FAILED", "CANCELLED").contains(to);
            default -> false;
        };
    }
}

