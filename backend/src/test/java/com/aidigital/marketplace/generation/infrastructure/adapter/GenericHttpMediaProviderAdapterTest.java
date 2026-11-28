package com.aidigital.marketplace.generation.infrastructure.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.aidigital.marketplace.generation.config.GenerationProperties;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationModelEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

class GenericHttpMediaProviderAdapterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void buildSubmitRequestAppliesBearerAndTemplatePlaceholders() {
        GenerationProviderEntity provider = provider("http://127.0.0.1:9", "BEARER");
        provider.setRequestTemplateJson("{\"prompt\":\"{{prompt}}\",\"model\":\"{{modelCode}}\",\"params\":\"{{params}}\"}");
        GenerationTaskEntity task = task();
        task.setParamsJson("{\"seed\":7}");
        GenericHttpMediaProviderAdapter adapter = adapter(true);

        BuiltHttpRequest request = adapter.buildSubmitRequest(new MediaSubmitCommand(provider, model(), task, "secret-token"));

        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.url()).isEqualTo("http://127.0.0.1:9/v1/jobs");
        assertThat(request.headers()).containsEntry("Authorization", "Bearer secret-token");
        assertThat(request.body()).contains("\"prompt\":\"a cat\"");
        assertThat(request.body()).contains("\"model\":\"image-v1\"");
        assertThat(request.body()).contains("\"seed\":7");
        assertThat(request.body()).doesNotContain("secret-token");
    }

    @Test
    void parseResponseOnlyMapsConfiguredFields() {
        String mapping = "{\"providerTaskId\":\"/id\",\"status\":\"/status\",\"statusMap\":{\"processing\":\"RUNNING\"},\"assets\":\"/data\",\"assetUrl\":\"url\"}";
        String raw = "{\"id\":\"job-1\",\"status\":\"processing\",\"internalScore\":99,\"data\":[{\"url\":\"https://cdn.example.com/a.png\",\"secret\":\"nope\"}]}";
        MediaProviderResult result = adapter(true).parseResponse(mapping, 200, raw);

        assertThat(result.providerTaskId()).isEqualTo("job-1");
        assertThat(result.mappedStatus()).isEqualTo("RUNNING");
        assertThat(result.assets()).hasSize(1);
        assertThat(result.assets().get(0).url()).isEqualTo("https://cdn.example.com/a.png");
        assertThat(result.extras().has("internalScore")).isTrue();
        assertThat(result.mappedStatus()).isNotEqualTo("SUCCEEDED");
    }

    @Test
    void parseResponseDoesNotInventSuccessWithoutMapping() {
        MediaProviderResult result = adapter(true).parseResponse("{}", 200, "{\"ok\":true,\"url\":\"https://evil.example/x\"}");
        assertThat(result.mappedStatus()).isNull();
        assertThat(result.errorCode()).isEqualTo("PROVIDER_RESPONSE_UNMAPPED");
        assertThat(result.assets()).isEmpty();
    }

    @Test
    void submitPostsAndParsesMappedAsyncJobId() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> auth = new AtomicReference<>();
        FakeApi api = startApi(body, auth);
        GenerationProviderEntity provider = provider(api.baseUrl(), "HEADER");
        provider.setAuthHeaderName("X-API-Key");
        provider.setResponseMappingJson("{\"providerTaskId\":\"/id\",\"status\":\"/state\",\"statusMap\":{\"queued\":\"RUNNING\"}}");
        GenericHttpMediaProviderAdapter adapter = adapter(true);

        MediaProviderResult result = adapter.submit(new MediaSubmitCommand(provider, model(), task(), "k-123"));

        assertThat(auth.get()).isEqualTo("k-123");
        assertThat(body.get()).contains("a cat");
        assertThat(result.providerTaskId()).isEqualTo("abc");
        assertThat(result.mappedStatus()).isEqualTo("RUNNING");
        assertThat(result.httpStatus()).isEqualTo(200);
    }

    @Test
    void submitDoesNotKeepRequestBodyOrQuerySecretInResult() throws Exception {
        FakeApi api = startApi(new AtomicReference<>(), new AtomicReference<>(), "{\"id\":\"abc\",\"state\":\"queued\",\"echo\":\"k-12345678\"}");
        GenerationProviderEntity provider = provider(api.baseUrl(), "QUERY");
        provider.setAuthQueryName("access");
        provider.setRequestTemplateJson("{\"prompt\":\"{{prompt}}\"}");
        provider.setResponseMappingJson("{\"providerTaskId\":\"/id\",\"status\":\"/state\",\"statusMap\":{\"queued\":\"RUNNING\"},\"errorMessage\":\"/echo\"}");
        GenericHttpMediaProviderAdapter adapter = adapter(true);

        MediaProviderResult result = adapter.submit(new MediaSubmitCommand(provider, model(), task(), "k-12345678"));

        assertThat(result.requestUrl()).isEqualTo(api.baseUrl() + "/v1/jobs");
        assertThat(result.requestUrl()).doesNotContain("k-12345678");
        assertThat(result.requestUrl()).doesNotContain("access=");
        assertThat(result.sanitizedRequestBody()).isEqualTo("{}");
        assertThat(result.sanitizedRequestBody()).doesNotContain("a cat");
        assertThat(result.extras().toString()).doesNotContain("k-12345678");
        assertThat(result.errorMessage()).isEqualTo("上游返回了不可展示的错误信息");
        assertThat(result.providerTaskId()).isEqualTo("abc");
    }

    @Test
    void submitWrapsTransportFailureWithoutCauseOrCredential() {
        GenerationProviderEntity provider = provider("http://127.0.0.1:1", "QUERY");
        provider.setAuthQueryName("access");
        GenericHttpMediaProviderAdapter adapter = adapter(true);

        assertThatThrownBy(() -> adapter.submit(new MediaSubmitCommand(provider, model(), task(), "k-12345678")))
                .isInstanceOf(MediaProviderException.class)
                .hasMessage("上游请求失败")
                .hasNoCause()
                .satisfies(ex -> {
                    MediaProviderException failure = (MediaProviderException) ex;
                    assertThat(failure.getCode()).isEqualTo("GENERATION_PROVIDER_REQUEST_FAILED");
                    assertThat(failure.getMessage()).doesNotContain("k-12345678");
                });
    }

    @Test
    void queryPathInterpolatesProviderTaskId() {
        GenerationProviderEntity provider = provider("http://127.0.0.1:9", "NONE");
        provider.setQueryPath("/v1/jobs/{{providerTaskId}}");
        provider.setQueryMethod("GET");
        GenerationTaskEntity task = task();
        task.setProviderTaskId("job/1");
        BuiltHttpRequest request = adapter(true).buildQueryRequest(new MediaQueryCommand(provider, model(), task, ""));
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.url()).isEqualTo("http://127.0.0.1:9/v1/jobs/job%2F1");
    }

    @Test
    void submitAddsConfiguredIdempotencyHeaderAndBodyField() throws Exception {
        GenerationProviderEntity provider = provider("http://127.0.0.1:9", "NONE");
        provider.setRequestTemplateJson("{\"prompt\":\"{{prompt}}\"}");
        provider.setExtraConfigJson("{\"idempotencyHeader\":\"X-Request-Id\",\"idempotencyField\":\"requestId\"}");
        GenerationTaskEntity task = task();
        task.setTaskNo("GEN-123");

        BuiltHttpRequest request = adapter(true).buildSubmitRequest(new MediaSubmitCommand(provider, model(), task, ""));

        assertThat(request.headers()).containsEntry("X-Request-Id", "GEN-123");
        assertThat(objectMapper.readTree(request.body()).get("requestId").asText()).isEqualTo("GEN-123");
    }

    @Test
    void rejectsAbsolutePathAsSsrf() {
        GenerationProviderEntity provider = provider("http://127.0.0.1:9", "NONE");
        provider.setSubmitPath("https://169.254.169.254/latest/meta-data");
        assertThatThrownBy(() -> adapter(true).buildSubmitRequest(new MediaSubmitCommand(provider, model(), task(), "")))
                .isInstanceOf(MediaProviderException.class)
                .hasMessageContaining("绝对 URL");
    }

    @Test
    void abortsOversizedChunkedResponseAndMarksSubmissionUnknownOn2xx() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/jobs", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 0);
            byte[] chunk = ("{\"padding\":\"" + "x".repeat(4000) + "\"}").getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(chunk);
                os.write(chunk);
            }
        });
        server.start();
        GenerationProperties properties = new GenerationProperties();
        properties.setAllowPrivateAddresses(true);
        properties.setHttpsOnly(false);
        properties.setHttpTimeoutMs(5000);
        properties.setMaxRawJsonChars(1024);
        GenericHttpMediaProviderAdapter boundedAdapter = new GenericHttpMediaProviderAdapter(
                objectMapper, properties, new GenerationHttpUrlGuard(properties));
        GenerationProviderEntity provider = provider("http://127.0.0.1:" + server.getAddress().getPort(), "NONE");

        MediaProviderResult result = boundedAdapter.submit(new MediaSubmitCommand(provider, model(), task(), ""));

        assertThat(result.mappedStatus()).isNull();
        assertThat(result.errorCode()).isEqualTo("GENERATION_RESPONSE_TOO_LARGE");
        assertThat(result.assets()).isEmpty();
    }

    private GenericHttpMediaProviderAdapter adapter(boolean allowPrivate) {
        GenerationProperties properties = new GenerationProperties();
        properties.setAllowPrivateAddresses(allowPrivate);
        properties.setHttpsOnly(false);
        properties.setHttpTimeoutMs(5000);
        properties.setMaxRawJsonChars(4096);
        return new GenericHttpMediaProviderAdapter(objectMapper, properties, new GenerationHttpUrlGuard(properties));
    }

    private FakeApi startApi(AtomicReference<String> body, AtomicReference<String> auth) throws IOException {
        return startApi(body, auth, "{\"id\":\"abc\",\"state\":\"queued\"}");
    }

    private FakeApi startApi(AtomicReference<String> body, AtomicReference<String> auth, String responseJson) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/jobs", exchange -> {
            auth.set(exchange.getRequestHeaders().getFirst("X-API-Key"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });
        server.start();
        return new FakeApi("http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static GenerationProviderEntity provider(String baseUrl, String authType) {
        GenerationProviderEntity provider = new GenerationProviderEntity();
        provider.setAdapterCode("GENERIC_HTTP");
        provider.setBaseUrl(baseUrl);
        provider.setAuthType(authType);
        provider.setSubmitPath("/v1/jobs");
        provider.setSubmitMethod("POST");
        provider.setExecutionMode("ASYNC");
        provider.setTimeoutMs(5000);
        return provider;
    }

    private static GenerationModelEntity model() {
        GenerationModelEntity model = new GenerationModelEntity();
        model.setCode("image-v1");
        model.setMediaType("IMAGE");
        return model;
    }

    private static GenerationTaskEntity task() {
        GenerationTaskEntity task = new GenerationTaskEntity();
        task.setPrompt("a cat");
        task.setMediaType("IMAGE");
        task.setParamsJson("{}");
        return task;
    }

    private record FakeApi(String baseUrl) {}
}
