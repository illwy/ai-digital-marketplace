package com.aidigital.marketplace.generation.infrastructure.adapter;

import java.util.Map;

public record BuiltHttpRequest(String method, String url, Map<String, String> headers, String body) {}

