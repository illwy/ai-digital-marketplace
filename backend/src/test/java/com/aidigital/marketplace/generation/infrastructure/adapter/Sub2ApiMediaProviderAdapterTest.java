package com.aidigital.marketplace.generation.infrastructure.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.aidigital.marketplace.generation.config.GenerationProperties;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationModelEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;
import com.aidigital.marketplace.shared.storage.PublicUploadStorage;
import com.aidigital.marketplace.shared.web.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

class Sub2ApiMediaProviderAdapterTest {

    // Fixture model ids observed from the gateway model list. Not credentials.
    private static final String OPENAI_IMAGE_MODEL = "gpt-image-2.5";
    private static final String GROK_IMAGE_MODEL = "grok-imagine-image";
    private static final String GROK_VIDEO_MODEL = "grok-imagine-video-1.5";
    private static final String PNG_BASE64 =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;
    private Path uploadDir;

    @BeforeEach
    void createUploadDir() throws IOException {
        uploadDir = Files.createTempDirectory("sub2-upload");
    }

    @AfterEach
    void stop() throws IOException {
        if (server != null) {
            server.stop(0);
        }
        if (uploadDir != null) {
            try (var walk = Files.walk(uploadDir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                        // Temp directory cleanup should not hide the assertion.
                    }
                });
            }
        }
    }

    @Test
    void registryKeepsGenericHttpAndSelectsSub2ApiMedia() {
        MediaProviderAdapterRegistry registry = new MediaProviderAdapterRegistry(List.of(
                genericAdapter(),
                adapter()));
        GenerationProviderEntity generic = provider("http://127.0.0.1:9/v1", "openai", "SYNC");
        generic.setAdapterCode("GENERIC_HTTP");
        GenerationProviderEntity media = provider("http://127.0.0.1:9/v1", "grok", "ASYNC");
        assertThat(registry.require(generic)).isInstanceOf(GenericHttpMediaProviderAdapter.class);
        assertThat(registry.require(media)).isInstanceOf(Sub2ApiMediaProviderAdapter.class);
    }

    @Test
    void submitsOpenAiImageGenerationAndStoresDecodedBytes() throws Exception {
        FakeApi api = start("/v1/images/generations", 200, imagePayload(PNG_BASE64));
        GenerationProviderEntity provider = provider(api.baseUrl, "openai", "ASYNC");
        GenerationTaskEntity task = task("IMAGE", "a cat", "{\"size\":\"1024x1024\",\"n\":1}");

        MediaProviderResult result = adapter(64).submit(new MediaSubmitCommand(provider, model(OPENAI_IMAGE_MODEL, "IMAGE"), task, "local-test-key"));

        assertThat(api.paths).containsExactly("/v1/images/generations");
        assertThat(api.paths).doesNotContain("/v1/images/generations/async");
        assertThat(api.methods).containsExactly("POST");
        assertThat(api.bodies.get(0)).contains("\"model\":\"" + OPENAI_IMAGE_MODEL + "\"");
        assertThat(api.bodies.get(0)).contains("\"prompt\":\"a cat\"");
        assertThat(api.bodies.get(0)).contains("\"size\":\"1024x1024\"");
        assertThat(api.bodies.get(0)).contains("\"n\":1");
        assertThat(api.authorizations).containsExactly("Bearer local-test-key");
        assertThat(result.mappedStatus()).isEqualTo("SUCCEEDED");
        assertThat(result.providerTaskId()).isNull();
        assertStoredPng(result);
        assertThat(result.toString()).doesNotContain("local-test-key");
    }

    @Test
    void submitsGrokImageWithChannelModelId() throws Exception {
        FakeApi api = start("/v1/images/generations", 200, imagePayload(PNG_BASE64));
        GenerationProviderEntity provider = provider(api.baseUrl, "grok", "ASYNC");

        MediaProviderResult result = adapter().submit(new MediaSubmitCommand(
                provider, model(GROK_IMAGE_MODEL, "IMAGE"), task("IMAGE", "a cat", "{}"), "local-test-key"));

        assertThat(api.paths).containsExactly("/v1/images/generations");
        assertThat(api.bodies.get(0)).contains(GROK_IMAGE_MODEL);
        assertThat(result.mappedStatus()).isEqualTo("SUCCEEDED");
        assertStoredPng(result);
        assertThat(result.extras().toString()).doesNotContain("local-test-key");
    }

    @Test
    void keepsAbsoluteImageUrlAndDoesNotWriteBase64() throws Exception {
        MediaProviderResult result = adapter().parse(200,
                "{\"data\":[{\"url\":\"https://cdn.example.com/cat.png\",\"b64_json\":\"" + PNG_BASE64 + "\"}]}",
                "https://gateway.example/v1/images/generations",
                "local-test-key");

        assertThat(result.mappedStatus()).isEqualTo("SUCCEEDED");
        assertThat(result.assets()).singleElement().extracting(MediaAssetDraft::url).isEqualTo("https://cdn.example.com/cat.png");
        assertUploadDirEmpty();
        assertThat(result.extras().toString()).doesNotContain(PNG_BASE64);
        assertThat(result.toString()).doesNotContain(PNG_BASE64);
    }

    @Test
    void storesBase64FromCompletedImageTaskWithoutPersistingPayload() throws Exception {
        MediaProviderResult result = adapter().parse(200,
                "{\"task_id\":\"imgtask_1\",\"object\":\"image.generation.task\",\"status\":\"completed\",\"result\":{\"data\":[{\"b64_json\":\"" + PNG_BASE64 + "\"}]}}",
                "https://gateway.example/v1/images/tasks/imgtask_1",
                "local-test-key");

        assertThat(result.mappedStatus()).isEqualTo("SUCCEEDED");
        assertThat(result.providerTaskId()).isEqualTo("imgtask_1");
        assertStoredPng(result);
    }

    @Test
    void queriesExistingImageTaskAndStoresDecodedBytes() throws Exception {
        FakeApi api = start("/v1/images/tasks/imgtask_1", 200,
                "{\"task_id\":\"imgtask_1\",\"object\":\"image.generation.task\",\"status\":\"completed\",\"result\":{\"data\":[{\"b64_json\":\"" + PNG_BASE64 + "\"}]}}");
        GenerationProviderEntity provider = provider(api.baseUrl, "openai", "ASYNC");
        GenerationTaskEntity task = task("IMAGE", "a cat", "{}");
        task.setProviderTaskId("imgtask_1");

        MediaProviderResult done = adapter().query(new MediaQueryCommand(provider, model(OPENAI_IMAGE_MODEL, "IMAGE"), task, "local-test-key"));

        assertThat(api.paths).containsExactly("/v1/images/tasks/imgtask_1");
        assertThat(api.methods).containsExactly("GET");
        assertThat(done.mappedStatus()).isEqualTo("SUCCEEDED");
        assertStoredPng(done);
    }

    @Test
    void forcesBearerEvenWhenProviderAuthIsNotBearer() throws Exception {
        FakeApi api = start("/v1/images/generations", 200,
                "{\"task_id\":\"imgtask_1\",\"object\":\"image.generation.task\",\"status\":\"processing\"}");
        GenerationProviderEntity provider = provider(api.baseUrl, "openai", "ASYNC");
        provider.setAuthType("HEADER");
        provider.setAuthHeaderName("X-Api-Key");

        adapter().submit(new MediaSubmitCommand(provider, model(OPENAI_IMAGE_MODEL, "IMAGE"), task("IMAGE", "a cat", "{}"), "local-test-key"));

        assertThat(api.authorizations).containsExactly("Bearer local-test-key");
        assertThat(provider.getAuthType()).isEqualTo("HEADER");
    }

    @Test
    void rejectsNonImageBase64WithoutPersistingPayload() throws Exception {
        MediaProviderResult result = adapter().parse(200,
                "{\"data\":[{\"b64_json\":\"QUJDRA==\"}]}",
                "https://gateway.example/v1/images/generations",
                "local-test-key");

        assertThat(result.mappedStatus()).isEqualTo("FAILED");
        assertThat(result.errorCode()).isEqualTo("GENERATION_ASSET_TYPE_UNSUPPORTED");
        assertThat(result.assets()).isEmpty();
        assertThat(result.errorMessage()).doesNotContain("QUJDRA");
        assertThat(result.extras().toString()).doesNotContain("QUJDRA");
        assertThat(result.toString()).doesNotContain("QUJDRA");
        assertUploadDirEmpty();
    }

    @Test
    void deletesEarlierImageWhenALaterPayloadCannotBeStored() throws Exception {
        MediaProviderResult result = adapter().parse(200,
                "{\"data\":[{\"b64_json\":\"" + PNG_BASE64 + "\"},{\"b64_json\":\"QUJDRA==\"}]}",
                "https://gateway.example/v1/images/generations",
                "local-test-key");

        assertThat(result.mappedStatus()).isEqualTo("FAILED");
        assertThat(result.assets()).isEmpty();
        assertThat(result.toString()).doesNotContain(PNG_BASE64);
        assertUploadDirEmpty();
    }

    @Test
    void refusesBinaryVideoContentInsteadOfSavingBytes() {
        MediaProviderResult result = adapter().parse(200, "\u0000\u0001mp4-bytes", "https://gateway.example/v1/videos/req_1/content", null);

        assertThat(result.errorCode()).isEqualTo("GENERATION_BINARY_CONTENT_UNSUPPORTED");
        assertThat(result.assets()).isEmpty();
        assertThat(result.extras().toString()).doesNotContain("mp4-bytes");
    }

    @Test
    void openAiPlatformCannotSubmitVideo() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        startCounter(hits);
        GenerationProviderEntity provider = provider(baseUrl(), "openai", "ASYNC");

        assertThatThrownBy(() -> adapter().submit(new MediaSubmitCommand(
                provider, model(GROK_VIDEO_MODEL, "VIDEO"), task("VIDEO", "waves", "{}"), "local-test-key")))
                .isInstanceOf(MediaProviderException.class)
                .extracting(ex -> ((MediaProviderException) ex).getCode())
                .isEqualTo("GENERATION_MEDIA_UNSUPPORTED");
        assertThat(hits).hasValue(0);
    }

    @Test
    void submitsAndPollsGrokVideoUntilDoneUrl() throws Exception {
        FakeApi api = startRouter();
        GenerationProviderEntity provider = provider(api.baseUrl, "grok", "ASYNC");
        GenerationModelEntity model = model(GROK_VIDEO_MODEL, "VIDEO");
        GenerationTaskEntity task = task("VIDEO", "a lighthouse", "{\"duration\":8,\"aspect_ratio\":\"16:9\",\"resolution\":\"720p\"}");
        task.setParamsJson("{\"duration\":8,\"aspect_ratio\":\"16:9\",\"resolution\":\"720p\",\"image_url\":\"https://cdn.example.com/ref.png\",\"reference_images\":[{\"image_url\":\"https://cdn.example.com/ref2.png\"}]}");
        Sub2ApiMediaProviderAdapter adapter = adapter();

        MediaProviderResult submitted = adapter.submit(new MediaSubmitCommand(provider, model, task, "local-test-key"));
        assertThat(submitted.providerTaskId()).isEqualTo("req_1");
        assertThat(submitted.mappedStatus()).isEqualTo("RUNNING");
        assertThat(api.paths.get(0)).isEqualTo("/v1/videos/generations");
        assertThat(api.bodies.get(0)).contains("\"duration\":8");
        assertThat(api.bodies.get(0)).contains("\"image\":{\"url\":\"https://cdn.example.com/ref.png\"}");
        assertThat(api.bodies.get(0)).contains("\"reference_images\":[{\"url\":\"https://cdn.example.com/ref2.png\"}]");

        task.setProviderTaskId(submitted.providerTaskId());
        api.phase = "in_progress";
        MediaProviderResult pending = adapter.query(new MediaQueryCommand(provider, model, task, "local-test-key"));
        assertThat(api.paths.get(1)).isEqualTo("/v1/videos/req_1");
        assertThat(api.methods.get(1)).isEqualTo("GET");
        assertThat(pending.mappedStatus()).isEqualTo("RUNNING");
        assertThat(pending.assets()).isEmpty();

        api.phase = "succeeded";
        MediaProviderResult done = adapter.query(new MediaQueryCommand(provider, model, task, "local-test-key"));
        assertThat(done.mappedStatus()).isEqualTo("SUCCEEDED");
        assertThat(done.assets()).hasSize(1);
        assertThat(done.assets().get(0).url()).isEqualTo("https://cdn.example.com/lighthouse.mp4");
        assertThat(done.assets().get(0).durationMs()).isEqualTo(8000);
        assertThat(api.paths).doesNotContain("/v1/videos/req_1/content");
        assertThat(done.extras().toString()).doesNotContain("local-test-key");
    }

    @Test
    void syncProviderIsPreflightFailureAndDoesNotCallUpstream() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        startCounter(hits);
        GenerationProviderEntity provider = provider(baseUrl(), "openai", "SYNC");

        assertThatThrownBy(() -> adapter().submit(new MediaSubmitCommand(
                provider, model(OPENAI_IMAGE_MODEL, "IMAGE"), task("IMAGE", "a cat", "{}"), "local-test-key")))
                .isInstanceOf(MediaProviderException.class)
                .extracting(ex -> ((MediaProviderException) ex).getCode())
                .isEqualTo("GENERATION_EXECUTION_MODE_UNSUPPORTED");
        assertThat(hits).hasValue(0);
    }

    @Test
    void dataUrlIsNotStoredButBase64BecomesLocalFile() throws Exception {
        MediaProviderResult result = adapter().parse(200,
                "{\"task_id\":\"imgtask_1\",\"object\":\"image.generation.task\",\"status\":\"completed\",\"image_url\":\"data:image/png;base64,QUJDRA\",\"result\":{\"data\":[{\"b64_json\":\"" + PNG_BASE64 + "\"}]}}",
                "https://gateway.example/v1/images/tasks/imgtask_1",
                "local-test-key");

        assertThat(result.mappedStatus()).isEqualTo("SUCCEEDED");
        assertStoredPng(result);
        assertThat(result.toString()).doesNotContain("data:image");
        assertThat(result.toString()).doesNotContain("QUJDRA");
    }

    @Test
    void dataUrlAloneIsNotStored() throws Exception {
        MediaProviderResult result = adapter().parse(200,
                "{\"data\":[{\"url\":\"data:image/png;base64,QUJDRA\"}]}",
                "https://gateway.example/v1/images/generations",
                "local-test-key");

        assertThat(result.mappedStatus()).isEqualTo("FAILED");
        assertThat(result.errorCode()).isEqualTo("GENERATION_ASSET_INLINE_UNSUPPORTED");
        assertThat(result.assets()).isEmpty();
        assertThat(result.toString()).doesNotContain("QUJDRA");
        assertUploadDirEmpty();
    }

    @Test
    void resolvesRelativeGrokVideoUrlAgainstProviderBase() {
        MediaProviderResult result = adapter().parse(200,
                "{\"status\":\"done\",\"request_id\":\"req_1\",\"video\":{\"url\":\"/v1/videos/req_1/content\"},\"video_url\":\"/v1/videos/req_1/content\"}",
                "https://media.example.com/v1/videos/req_1?token=local-test-key",
                "local-test-key");

        assertThat(result.mappedStatus()).isEqualTo("SUCCEEDED");
        assertThat(result.assets()).singleElement().satisfies(asset -> {
            assertThat(asset.url()).isEqualTo("https://media.example.com/v1/videos/req_1/content");
            assertThat(asset.mimeType()).isEqualTo("video/mp4");
        });
        assertThat(result.toString()).doesNotContain("local-test-key");
        assertThat(result.toString()).doesNotContain("token=");
    }

    @Test
    void resolvesRelativeVideoUrlFieldWhenVideoObjectHasNoUrl() {
        MediaProviderResult result = adapter().parse(200,
                "{\"status\":\"succeeded\",\"request_id\":\"req_1\",\"video_url\":\"/v1/videos/req_1/content\"}",
                "https://kedaya.example.com/v1/videos/req_1",
                null);

        assertThat(result.mappedStatus()).isEqualTo("SUCCEEDED");
        assertThat(result.assets()).singleElement()
                .extracting(MediaAssetDraft::url)
                .isEqualTo("https://kedaya.example.com/v1/videos/req_1/content");
    }

    @Test
    void rejectsOffOriginAndCredentialBearingVideoPaths() {
        Sub2ApiMediaProviderAdapter adapter = adapter();
        MediaProviderResult protocolRelative = adapter.parse(200,
                "{\"status\":\"done\",\"request_id\":\"req_1\",\"video\":{\"url\":\"//evil.example.com/v1/videos/req_1/content\"}}",
                "https://media.example.com/v1/videos/req_1",
                "local-test-key");
        MediaProviderResult credentialPath = adapter.parse(200,
                "{\"status\":\"done\",\"request_id\":\"req_1\",\"video\":{\"url\":\"/v1/videos/local-test-key/content\"}}",
                "https://media.example.com/v1/videos/req_1",
                "local-test-key");
        MediaProviderResult escaped = adapter.parse(200,
                "{\"status\":\"done\",\"request_id\":\"req_1\",\"video\":{\"url\":\"/v1/../secret\"}}",
                "https://media.example.com/v1/videos/req_1",
                null);

        assertThat(protocolRelative.mappedStatus()).isEqualTo("FAILED");
        assertThat(protocolRelative.errorCode()).isEqualTo("GENERATION_ASSET_URL_MISSING");
        assertThat(protocolRelative.toString()).doesNotContain("evil.example.com");
        assertThat(credentialPath.assets()).isEmpty();
        assertThat(credentialPath.toString()).doesNotContain("local-test-key");
        assertThat(escaped.errorCode()).isEqualTo("GENERATION_ASSET_URL_MISSING");
        assertThat(escaped.toString()).doesNotContain("secret");
    }

    @Test
    void relativeImageUrlIsNotResolvedAgainstProvider() {
        MediaProviderResult result = adapter().parse(200,
                "{\"data\":[{\"url\":\"/v1/images/cat.png\"}]}",
                "https://media.example.com/v1/images/generations",
                null);

        assertThat(result.mappedStatus()).isEqualTo("FAILED");
        assertThat(result.errorCode()).isEqualTo("GENERATION_ASSET_INLINE_UNSUPPORTED");
        assertThat(result.assets()).isEmpty();
    }

    @Test
    void downloadsProviderVideoContentWithBearerAndStoresLocalMp4() throws Exception {
        byte[] mp4 = mp4Fixture();
        FakeApi api = startVideoContent(mp4, 200, false);
        GenerationProviderEntity provider = provider(api.baseUrl, "grok", "ASYNC");
        GenerationModelEntity model = model(GROK_VIDEO_MODEL, "VIDEO");
        GenerationTaskEntity task = task("VIDEO", "a boat", "{}");
        task.setProviderTaskId("req_1");

        MediaProviderResult result = adapter().query(new MediaQueryCommand(provider, model, task, "local-test-key"));

        assertThat(result.mappedStatus()).isEqualTo("SUCCEEDED");
        assertThat(result.assets()).singleElement().satisfies(asset -> {
            assertThat(asset.url()).matches("/api/v1/uploads/[0-9a-f]{32}\\.mp4");
            assertThat(asset.mimeType()).isEqualTo("video/mp4");
            assertThat(PublicUploadStorage.isPublicUploadUrl(asset.url())).isTrue();
        });
        Path file = uploadDir.resolve(result.assets().get(0).url().substring(PublicUploadStorage.PUBLIC_PREFIX.length()));
        assertThat(Files.readAllBytes(file)).isEqualTo(mp4);
        assertThat(api.authorizations).contains("Bearer local-test-key");
        assertThat(api.paths).contains("/v1/videos/req_1/content");
        assertThat(result.toString()).doesNotContain("local-test-key");
    }

    @Test
    void providerVideoContentFailureDoesNotStoreBytesOrLeakCredential() throws Exception {
        FakeApi api = startVideoContent("not-video".getBytes(StandardCharsets.UTF_8), 200, false);
        GenerationProviderEntity provider = provider(api.baseUrl, "grok", "ASYNC");
        GenerationTaskEntity task = task("VIDEO", "a boat", "{}");
        task.setProviderTaskId("req_1");

        MediaProviderResult badType = adapter().query(
                new MediaQueryCommand(provider, model(GROK_VIDEO_MODEL, "VIDEO"), task, "local-test-key"));

        assertThat(badType.mappedStatus()).isEqualTo("FAILED");
        assertThat(badType.errorCode()).isEqualTo("GENERATION_ASSET_TYPE_UNSUPPORTED");
        assertThat(badType.assets()).isEmpty();
        assertThat(badType.toString()).doesNotContain("local-test-key");
        assertUploadDirEmpty();

        server.stop(0);
        FakeApi denied = startVideoContent(mp4Fixture(), 401, false);
        MediaProviderResult unauthorized = adapter().query(new MediaQueryCommand(
                provider(denied.baseUrl, "grok", "ASYNC"), model(GROK_VIDEO_MODEL, "VIDEO"), task, "local-test-key"));
        assertThat(unauthorized.mappedStatus()).isEqualTo("FAILED");
        assertThat(unauthorized.errorCode()).isEqualTo("GENERATION_ASSET_FETCH_FAILED");
        assertThat(unauthorized.toString()).doesNotContain("local-test-key");
        assertUploadDirEmpty();
    }

    @Test
    void doesNotFollowProviderVideoRedirect() throws Exception {
        AtomicInteger redirected = new AtomicInteger();
        HttpServer sink = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        sink.createContext("/", exchange -> {
            redirected.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        sink.start();
        try {
            FakeApi api = startVideoContent(mp4Fixture(), 302, true);
            api.redirectTo = "http://127.0.0.1:" + sink.getAddress().getPort() + "/steal";
            GenerationTaskEntity task = task("VIDEO", "a boat", "{}");
            task.setProviderTaskId("req_1");

            MediaProviderResult result = adapter().query(new MediaQueryCommand(
                    provider(api.baseUrl, "grok", "ASYNC"), model(GROK_VIDEO_MODEL, "VIDEO"), task, "local-test-key"));

            assertThat(result.mappedStatus()).isEqualTo("FAILED");
            assertThat(result.errorCode()).isEqualTo("GENERATION_ASSET_FETCH_FAILED");
            assertThat(redirected).hasValue(0);
            assertUploadDirEmpty();
        } finally {
            sink.stop(0);
        }
    }

    @Test
    void grokVideoReferenceRejectsLoopbackBeforeBuildingRequest() {
        GenerationProperties properties = new GenerationProperties();
        properties.setHttpsOnly(false);
        GenerationHttpUrlGuard strictGuard = new GenerationHttpUrlGuard(properties) {
            @Override
            public URI requireSafeHttpUrl(String raw) {
                if (raw.startsWith("https://gateway.example/")) {
                    return URI.create(raw);
                }
                return super.requireSafeHttpUrl(raw);
            }
        };
        Sub2ApiMediaProviderAdapter guarded = new Sub2ApiMediaProviderAdapter(
                objectMapper,
                properties,
                new GenericHttpRequestFactory(objectMapper, strictGuard),
                new PinnedGenerationHttpClient(strictGuard),
                strictGuard,
                uploads());
        GenerationProviderEntity provider = provider("https://gateway.example/v1", "grok", "ASYNC");
        GenerationTaskEntity task = task("VIDEO", "a cat running", "{\"image_url\":\"http://127.0.0.1/latest\"}");

        assertThatThrownBy(() -> guarded.buildSubmitRequest(
                new MediaSubmitCommand(provider, model(GROK_VIDEO_MODEL, "VIDEO"), task, "local-test-key")))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_URL_FORBIDDEN");
    }

    @Test
    void unknownVideoStatusWithRequestIdIsTerminalNotRunning() {
        MediaProviderResult result = adapter().parse(200,
                "{\"status\":\"unrecognized_state\",\"request_id\":\"req_1\"}",
                "https://gateway.example/v1/videos/req_1",
                null);

        assertThat(result.mappedStatus()).isEqualTo("FAILED");
        assertThat(result.errorCode()).isEqualTo("GENERATION_PROVIDER_STATUS_UNKNOWN");
    }

    private FakeApi start(String path, int status, String responseJson) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        FakeApi api = new FakeApi("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
        server.createContext(path, exchange -> {
            api.paths.add(exchange.getRequestURI().getPath());
            api.methods.add(exchange.getRequestMethod());
            api.authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            api.contentTypes.add(exchange.getRequestHeaders().getFirst("Content-Type"));
            api.bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
            byte[] response = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, response.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });
        server.start();
        return api;
    }

    private FakeApi startRouter() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        FakeApi api = new FakeApi("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
        server.createContext("/v1/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            api.paths.add(path);
            api.methods.add(exchange.getRequestMethod());
            api.authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            api.bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String json = switch (path) {
                case "/v1/videos/generations" -> "{\"request_id\":\"req_1\"}";
                case "/v1/videos/req_1" -> switch (api.phase) {
                    case "in_progress" -> "{\"status\":\"in_progress\",\"request_id\":\"req_1\"}";
                    case "succeeded" -> "{\"status\":\"succeeded\",\"request_id\":\"req_1\",\"video\":{\"url\":\"https://cdn.example.com/lighthouse.mp4\",\"duration\":8}}";
                    default -> "{\"status\":\"done\",\"request_id\":\"req_1\",\"video\":{\"url\":\"https://cdn.example.com/lighthouse.mp4\",\"duration\":8}}";
                };
                case "/v1/images/generations/async" -> "{\"id\":\"imgtask_1\",\"task_id\":\"imgtask_1\",\"object\":\"image.generation.task\",\"status\":\"processing\"}";
                case "/v1/images/tasks/imgtask_1" -> "{\"id\":\"imgtask_1\",\"task_id\":\"imgtask_1\",\"object\":\"image.generation.task\",\"status\":\"completed\",\"image_url\":\"https://cdn.example.com/cat.png\",\"result\":{\"data\":[{\"url\":\"https://cdn.example.com/cat.png\",\"b64_json\":\"QUJDRA\"}]}}";
                default -> "{\"error\":{\"message\":\"unexpected\"}}";
            };
            byte[] response = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });
        server.start();
        return api;
    }

    private void startCounter(AtomicInteger hits) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        server.start();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    private Sub2ApiMediaProviderAdapter adapter() {
        return adapter(4096);
    }

    private Sub2ApiMediaProviderAdapter adapter(int maxRawJsonChars) {
        return adapter(maxRawJsonChars, "");
    }

    private Sub2ApiMediaProviderAdapter adapter(int maxRawJsonChars, String publicAssetBaseUrl) {
        GenerationProperties properties = new GenerationProperties();
        properties.setHttpsOnly(false);
        properties.setAllowPrivateAddresses(true);
        properties.setHttpTimeoutMs(5000);
        properties.setLeaseTimeoutSeconds(30);
        properties.setMaxRawJsonChars(maxRawJsonChars);
        properties.setPublicAssetBaseUrl(publicAssetBaseUrl);
        GenerationHttpUrlGuard guard = new GenerationHttpUrlGuard(properties) {
            @Override
            public URI requireSafeHttpUrl(String raw) {
                URI uri = URI.create(raw);
                if (uri.getHost() != null && uri.getHost().endsWith(".example.com")) {
                    return uri;
                }
                return super.requireSafeHttpUrl(raw);
            }
        };
        return new Sub2ApiMediaProviderAdapter(objectMapper, properties, guard, uploads());
    }

    private PublicUploadStorage uploads() {
        return new PublicUploadStorage(uploadDir.toString());
    }

    private void assertStoredPng(MediaProviderResult result) throws IOException {
        assertThat(result.assets()).hasSize(1);
        String url = result.assets().get(0).url();
        assertThat(url).matches("/api/v1/uploads/[0-9a-f]{32}\\.png");
        assertThat(result.assets().get(0).mimeType()).isEqualTo("image/png");
        assertThat(result.extras().toString()).doesNotContain(PNG_BASE64);
        assertThat(result.sanitizedRequestBody()).doesNotContain(PNG_BASE64);
        assertThat(result.toString()).doesNotContain(PNG_BASE64);
        Path file = uploadDir.resolve(url.substring(PublicUploadStorage.PUBLIC_PREFIX.length()));
        assertThat(Files.readAllBytes(file)).isEqualTo(Base64.getDecoder().decode(PNG_BASE64));
    }

    private void assertUploadDirEmpty() throws IOException {
        try (var listed = Files.list(uploadDir)) {
            assertThat(listed.toList()).isEmpty();
        }
    }

    private static String imagePayload(String encoded) {
        return "{\"data\":[{\"b64_json\":\"" + encoded + "\"}]}";
    }

    private GenericHttpMediaProviderAdapter genericAdapter() {
        GenerationProperties properties = new GenerationProperties();
        properties.setHttpsOnly(false);
        properties.setAllowPrivateAddresses(true);
        return new GenericHttpMediaProviderAdapter(objectMapper, properties, new GenerationHttpUrlGuard(properties));
    }

    private static GenerationProviderEntity provider(String baseUrl, String platform, String executionMode) {
        GenerationProviderEntity provider = new GenerationProviderEntity();
        provider.setAdapterCode(Sub2ApiMediaProviderAdapter.ADAPTER_CODE);
        provider.setBaseUrl(baseUrl);
        provider.setAuthType("BEARER");
        provider.setSubmitPath("/unused");
        provider.setSubmitMethod("POST");
        provider.setExecutionMode(executionMode);
        provider.setExtraConfigJson("{\"platform\":\"" + platform + "\"}");
        provider.setTimeoutMs(5000);
        return provider;
    }

    private static GenerationModelEntity model(String code, String media) {
        GenerationModelEntity model = new GenerationModelEntity();
        model.setCode(code);
        model.setMediaType(media);
        return model;
    }

    private static GenerationTaskEntity task(String media, String prompt, String params) {
        GenerationTaskEntity task = new GenerationTaskEntity();
        task.setMediaType(media);
        task.setPrompt(prompt);
        task.setParamsJson(params);
        task.setTaskNo("GEN-1");
        return task;
    }

    private FakeApi startVideoContent(byte[] content, int contentStatus, boolean redirect) throws IOException {
        if (server != null) {
            server.stop(0);
        }
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        FakeApi api = new FakeApi("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
        server.createContext("/v1/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            api.paths.add(path);
            api.methods.add(exchange.getRequestMethod());
            api.authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.getRequestBody().readAllBytes();
            if ("/v1/videos/req_1/content".equals(path)) {
                if (redirect) {
                    exchange.getResponseHeaders().add("Location", api.redirectTo);
                    exchange.sendResponseHeaders(contentStatus, -1);
                    exchange.close();
                    return;
                }
                if (contentStatus != 200) {
                    byte[] error = "nope".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(contentStatus, error.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(error);
                    }
                    return;
                }
                exchange.getResponseHeaders().add("Content-Type", "video/mp4");
                exchange.sendResponseHeaders(200, content.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(content);
                }
                return;
            }
            byte[] json = "{\"status\":\"done\",\"request_id\":\"req_1\",\"video\":{\"url\":\"/v1/videos/req_1/content\"}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, json.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(json);
            }
        });
        server.start();
        return api;
    }

    private static byte[] mp4Fixture() {
        return new byte[] {0x00, 0x00, 0x00, 0x18, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 0, 0};
    }

    @Test
    void submitsImageEditMultipartWithLocalSingleAndMultipleReferenceImages() throws Exception {
        byte[] pngBytes = Base64.getDecoder().decode(PNG_BASE64);
        PublicUploadStorage storage = uploads();
        String ref1 = storage.storeReferenceImage(pngBytes).publicUrl();
        String ref2 = storage.storeReferenceImage(pngBytes).publicUrl();

        FakeApi api = start("/v1/images/edits", 200, imagePayload(PNG_BASE64));
        GenerationProviderEntity provider = provider(api.baseUrl, "openai", "ASYNC");
        GenerationTaskEntity singleTask = task(
                "IMAGE",
                "add sunglasses",
                "{\"size\":\"1536x1024\",\"quality\":\"high\",\"image_url\":\"" + ref1 + "\"}");

        MediaProviderResult singleResult = adapter().submit(
                new MediaSubmitCommand(provider, model(OPENAI_IMAGE_MODEL, "IMAGE"), singleTask, "local-test-key"));

        assertThat(api.paths).containsExactly("/v1/images/edits");
        assertThat(api.contentTypes.get(0)).startsWith("multipart/form-data; boundary=");
        assertThat(api.bodies.get(0)).contains("name=\"model\"\r\n\r\n" + OPENAI_IMAGE_MODEL);
        assertThat(api.bodies.get(0)).contains("name=\"prompt\"\r\n\r\nadd sunglasses");
        assertThat(api.bodies.get(0)).contains("name=\"size\"\r\n\r\n1536x1024");
        assertThat(api.bodies.get(0)).contains("name=\"quality\"\r\n\r\nhigh");
        assertThat(api.bodies.get(0)).contains("name=\"image\"; filename=\"");
        assertThat(singleResult.mappedStatus()).isEqualTo("SUCCEEDED");
        assertThat(singleResult.assets()).hasSize(1);

        GenerationTaskEntity multiTask = task(
                "IMAGE",
                "blend both scenes",
                "{\"image_url\":\"" + ref1 + "\",\"reference_images\":[\"" + ref1 + "\",\"" + ref2 + "\"]}");
        MediaProviderResult multiResult = adapter().submit(
                new MediaSubmitCommand(provider, model(GROK_IMAGE_MODEL, "IMAGE"), multiTask, "local-test-key"));

        assertThat(api.bodies.get(1)).contains("name=\"image[]\"; filename=\"");
        assertThat(multiResult.mappedStatus()).isEqualTo("SUCCEEDED");
    }

    @Test
    void submitsImageEditMultipartWithExternalImageUrl() throws Exception {
        byte[] pngBytes = Base64.getDecoder().decode(PNG_BASE64);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        FakeApi api = new FakeApi("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
        server.createContext("/ref.png", exchange -> {
            api.paths.add(exchange.getRequestURI().getPath());
            exchange.getResponseHeaders().add("Content-Type", "image/png");
            exchange.sendResponseHeaders(200, pngBytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(pngBytes);
            }
        });
        server.createContext("/v1/images/edits", exchange -> {
            api.paths.add(exchange.getRequestURI().getPath());
            api.contentTypes.add(exchange.getRequestHeaders().getFirst("Content-Type"));
            api.bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
            byte[] response = imagePayload(PNG_BASE64).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });
        server.start();

        String externalRef = "http://127.0.0.1:" + server.getAddress().getPort() + "/ref.png";
        GenerationProviderEntity provider = provider(api.baseUrl, "openai", "ASYNC");
        GenerationTaskEntity task = task("IMAGE", "restyle", "{\"image_url\":\"" + externalRef + "\"}");

        MediaProviderResult result = adapter().submit(
                new MediaSubmitCommand(provider, model(OPENAI_IMAGE_MODEL, "IMAGE"), task, "local-test-key"));

        assertThat(api.paths).containsExactly("/ref.png", "/v1/images/edits");
        assertThat(api.contentTypes.get(0)).startsWith("multipart/form-data; boundary=");
        assertThat(api.bodies.get(0)).contains("name=\"image\"; filename=\"reference.png\"");
        assertThat(result.mappedStatus()).isEqualTo("SUCCEEDED");
    }

    @Test
    void grokVideoResolvesLocalReferenceImageViaPublicBaseOrDataUri() throws Exception {
        byte[] pngBytes = Base64.getDecoder().decode(PNG_BASE64);
        String ref = uploads().storeReferenceImage(pngBytes).publicUrl();
        FakeApi api = startRouter();
        GenerationProviderEntity provider = provider(api.baseUrl, "grok", "ASYNC");
        GenerationModelEntity model = model(GROK_VIDEO_MODEL, "VIDEO");
        GenerationTaskEntity task = task(
                "VIDEO",
                "animate portrait",
                "{\"duration\":6,\"aspect_ratio\":\"16:9\",\"resolution\":\"720p\",\"image_url\":\"" + ref + "\"}");

        MediaProviderResult withBase = adapter(4096, "https://assets.example.com")
                .submit(new MediaSubmitCommand(provider, model, task, "local-test-key"));
        assertThat(withBase.mappedStatus()).isEqualTo("RUNNING");
        assertThat(api.bodies.get(0)).contains("\"image\":{\"url\":\"https://assets.example.com" + ref + "\"}");

        MediaProviderResult inline = adapter(4096, "")
                .submit(new MediaSubmitCommand(provider, model, task, "local-test-key"));
        assertThat(inline.mappedStatus()).isEqualTo("RUNNING");
        assertThat(api.bodies.get(1)).contains("\"image\":{\"url\":\"data:image/png;base64," + PNG_BASE64 + "\"}");
        assertThat(inline.toString()).doesNotContain(PNG_BASE64);
    }

    @Test
    void sub2Api2xxMalformedOrNonObjectResponseLeavesMappedStatusNull() {
        Sub2ApiMediaProviderAdapter adapter = adapter();
        MediaProviderResult nonJson200 = adapter.parse(200, "not-json", "https://gateway.example/v1/images/generations", null);
        MediaProviderResult array200 = adapter.parse(200, "[1,2,3]", "https://gateway.example/v1/images/generations", null);
        MediaProviderResult badJson400 = adapter.parse(400, "not-json", "https://gateway.example/v1/images/generations", null);

        assertThat(nonJson200.mappedStatus()).isNull();
        assertThat(array200.mappedStatus()).isNull();
        assertThat(badJson400.mappedStatus()).isEqualTo("FAILED");
    }

    private static final class FakeApi {
        private final String baseUrl;
        private final List<String> paths = new ArrayList<>();
        private final List<String> methods = new ArrayList<>();
        private final List<String> bodies = new ArrayList<>();
        private final List<String> authorizations = new ArrayList<>();
        private final List<String> contentTypes = new ArrayList<>();
        private String phase = "submit";
        private String redirectTo;

        private FakeApi(String baseUrl) {
            this.baseUrl = baseUrl;
        }
    }
}
