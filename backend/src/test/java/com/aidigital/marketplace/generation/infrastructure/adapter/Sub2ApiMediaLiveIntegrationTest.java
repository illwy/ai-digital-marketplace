package com.aidigital.marketplace.generation.infrastructure.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.aidigital.marketplace.generation.config.GenerationProperties;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationModelEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;
import com.aidigital.marketplace.shared.storage.PublicUploadStorage;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Opt-in live smoke tests. They submit real image/video jobs and may incur provider charges.
 * They are skipped unless GENERATION_LIVE_INTEGRATION=true is explicitly supplied.
 * Default runs use the fake adapter tests and local fixtures only.
 */
class Sub2ApiMediaLiveIntegrationTest {

    private static final String BASE_URL = "https://kedaya.ai/v1";
    private static final ObjectMapper JSON = new ObjectMapper();
    private Path uploadDir;

    @AfterEach
    void deleteUploads() throws IOException {
        if (uploadDir == null) {
            return;
        }
        try (var walk = Files.walk(uploadDir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Cleanup must not hide an opted-in live assertion.
                }
            });
        }
    }

    @Test
    @Timeout(value = 7, unit = java.util.concurrent.TimeUnit.MINUTES)
    void liveOpenAiImageGenerationCompletes() throws Exception {
        String credential = liveCredential("GENERATION_OPENAI_IMAGE_API_KEY");
        GenerationProviderEntity provider = provider("openai", "GENERATION_OPENAI_IMAGE_API_KEY");
        GenerationModelEntity model = model("gpt-image-2", "IMAGE");
        GenerationTaskEntity task = task("IMAGE", "A simple blue circle on a plain white background", "{\"size\":\"1024x1024\",\"n\":1}");

        MediaProviderResult result = submitAndPoll(provider, model, task, credential);

        assertThat(result.mappedStatus()).as("upstream error code: %s", result.errorCode()).isEqualTo("SUCCEEDED");
        assertThat(result.assets()).isNotEmpty();
        assertThat(result.assets()).allSatisfy(asset -> assertLocalImage(asset.url()));
        assertThat(result.toString()).doesNotContain("b64_json");
    }

    @Test
    @Timeout(value = 7, unit = java.util.concurrent.TimeUnit.MINUTES)
    void liveGrokImageGenerationCompletes() throws Exception {
        String credential = liveCredential("GENERATION_GROK_MEDIA_API_KEY");
        GenerationProviderEntity provider = provider("grok", "GENERATION_GROK_MEDIA_API_KEY");
        GenerationModelEntity model = model("grok-imagine-image", "IMAGE");
        GenerationTaskEntity task = task("IMAGE", "A simple green leaf on a plain light background", "{\"n\":1}");

        MediaProviderResult result = submitAndPoll(provider, model, task, credential);

        assertThat(result.mappedStatus()).as("upstream error code: %s", result.errorCode()).isEqualTo("SUCCEEDED");
        assertThat(result.assets()).isNotEmpty();
        assertThat(result.assets()).allSatisfy(asset -> assertLocalImage(asset.url()));
        assertThat(result.toString()).doesNotContain("b64_json");
    }

    @Test
    @Timeout(value = 12, unit = java.util.concurrent.TimeUnit.MINUTES)
    void liveGrokVideoGenerationCompletesWithAccessibleAbsoluteUrl() throws Exception {
        String credential = liveCredential("GENERATION_GROK_MEDIA_API_KEY");
        GenerationProviderEntity provider = provider("grok", "GENERATION_GROK_MEDIA_API_KEY");
        GenerationModelEntity model = model("grok-imagine-video", "VIDEO");
        GenerationTaskEntity task = task("VIDEO", "A short cinematic shot of a red paper boat floating on calm water", "{}");

        MediaProviderResult result = submitAndPoll(provider, model, task, credential);

        assertThat(result.mappedStatus()).as("upstream error code: %s", result.errorCode()).isEqualTo("SUCCEEDED");
        assertThat(result.assets()).singleElement().satisfies(asset -> {
            assertThat(asset.url()).startsWith("https://kedaya.ai/v1/videos/");
            assertThat(asset.url()).endsWith("/content");
            assertThat(asset.url()).doesNotContain("?");
            assertThat(asset.url()).doesNotContain(credential);
            if (asset.durationMs() != null) {
                assertThat(asset.durationMs()).isPositive();
            }
        });
        assertThat(result.toString()).doesNotContain(credential);
    }

    private MediaProviderResult submitAndPoll(
            GenerationProviderEntity provider,
            GenerationModelEntity model,
            GenerationTaskEntity task,
            String credential) throws InterruptedException, IOException {
        GenerationProperties properties = new GenerationProperties();
        properties.setHttpsOnly(true);
        properties.setAllowPrivateAddresses(false);
        properties.setHttpTimeoutMs(180_000);
        properties.setLeaseTimeoutSeconds(240);
        properties.setMaxRawJsonChars(32_768);
        uploadDir = Files.createTempDirectory("sub2-live-upload");
        // The live test is explicitly allowlisted for the known provider hostname. The normal
        // production guard remains strict and still rejects private/reserved addresses.
        Sub2ApiMediaProviderAdapter adapter = new Sub2ApiMediaProviderAdapter(
                JSON, properties, new GenerationHttpUrlGuard(properties) {
                    @Override
                    public java.net.URI requireSafeHttpUrl(String raw) {
                        java.net.URI uri;
                        try {
                            uri = java.net.URI.create(raw);
                        } catch (IllegalArgumentException ex) {
                            return super.requireSafeHttpUrl(raw);
                        }
                        if ("kedaya.ai".equalsIgnoreCase(uri.getHost())) {
                            return uri;
                        }
                        return super.requireSafeHttpUrl(raw);
                    }
                }, new PublicUploadStorage(uploadDir.toString()));

        MediaProviderResult result = adapter.submit(new MediaSubmitCommand(provider, model, task, credential));
        task.setProviderTaskId(result.providerTaskId());
        for (int attempt = 0; attempt < 120 && "RUNNING".equals(result.mappedStatus()); attempt++) {
            Thread.sleep(Duration.ofSeconds(5).toMillis());
            result = adapter.query(new MediaQueryCommand(provider, model, task, credential));
        }
        return result;
    }

    private static String liveCredential(String envName) {
        Assumptions.assumeTrue("true".equalsIgnoreCase(System.getenv("GENERATION_LIVE_INTEGRATION")),
                "Live tests submit billable media requests; opt in explicitly with GENERATION_LIVE_INTEGRATION=true");
        String value = System.getenv(envName);
        Assumptions.assumeTrue(value != null && !value.isBlank(), envName + " is not configured");
        return value;
    }

    private static GenerationProviderEntity provider(String platform, String credentialEnv) {
        GenerationProviderEntity provider = new GenerationProviderEntity();
        provider.setAdapterCode(Sub2ApiMediaProviderAdapter.ADAPTER_CODE);
        provider.setBaseUrl(BASE_URL);
        provider.setAuthType("BEARER");
        provider.setCredentialEnvName(credentialEnv);
        provider.setExecutionMode("ASYNC");
        provider.setSubmitPath("/images/generations");
        provider.setSubmitMethod("POST");
        provider.setQueryPath("/videos/{{providerTaskId}}");
        provider.setQueryMethod("GET");
        provider.setTimeoutMs(180_000);
        provider.setExtraConfigJson(JSON.createObjectNode().put("platform", platform).toString());
        return provider;
    }

    private static GenerationModelEntity model(String code, String mediaType) {
        GenerationModelEntity model = new GenerationModelEntity();
        model.setCode(code);
        model.setMediaType(mediaType);
        return model;
    }

    private static GenerationTaskEntity task(String mediaType, String prompt, String params) throws Exception {
        GenerationTaskEntity task = new GenerationTaskEntity();
        task.setTaskNo("LIVE-SMOKE-" + System.nanoTime());
        task.setMediaType(mediaType);
        task.setPrompt(prompt);
        task.setParamsJson(params);
        return task;
    }

    private void assertLocalImage(String url) {
        assertThat(url).matches("/api/v1/uploads/[0-9a-f]{32}\\.(png|jpg|jpeg|webp|gif)");
        assertThat(url).doesNotContain("b64");
        try {
            assertThat(Files.size(uploadDir.resolve(url.substring(PublicUploadStorage.PUBLIC_PREFIX.length())))).isPositive();
        } catch (IOException ex) {
            throw new AssertionError("stored image missing", ex);
        }
    }
}
