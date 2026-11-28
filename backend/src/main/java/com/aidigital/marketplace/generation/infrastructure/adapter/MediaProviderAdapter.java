package com.aidigital.marketplace.generation.infrastructure.adapter;

public interface MediaProviderAdapter {

    boolean supports(String adapterCode);

    BuiltHttpRequest buildSubmitRequest(MediaSubmitCommand command);

    BuiltHttpRequest buildQueryRequest(MediaQueryCommand command);

    BuiltHttpRequest buildCancelRequest(MediaCancelCommand command);

    MediaProviderResult parseResponse(String mappingJson, int httpStatus, String rawBody);

    MediaProviderResult submit(MediaSubmitCommand command);

    MediaProviderResult query(MediaQueryCommand command);

    MediaProviderResult cancel(MediaCancelCommand command);
}

