package com.aidigital.marketplace.generation.domain;

import java.util.Set;

public enum GenerationMediaType {
    IMAGE,
    VIDEO;

    private static final Set<String> VALUES = Set.of(IMAGE.name(), VIDEO.name());

    public static boolean isValid(String value) {
        return value != null && VALUES.contains(value);
    }
}

