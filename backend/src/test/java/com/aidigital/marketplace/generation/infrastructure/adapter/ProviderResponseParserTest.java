package com.aidigital.marketplace.generation.infrastructure.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class ProviderResponseParserTest {

    private final ProviderResponseParser parser = new ProviderResponseParser(new ObjectMapper());

    @Test
    void recursivelyRemovesSensitiveFieldsFromProviderExtras() {
        MediaProviderResult result = parser.parse(
                "{\"providerTaskId\":\"/id\",\"status\":\"/status\",\"statusMap\":{\"done\":\"SUCCEEDED\"}}",
                200,
                "{\"id\":\"job-1\",\"status\":\"done\",\"nested\":{\"apiToken\":\"secret\",\"safe\":\"ok\"},\"items\":[{\"authorization\":\"Bearer secret\",\"name\":\"asset\"}]}",
                "https://provider.example/jobs",
                "{}");

        assertThat(result.extras().at("/nested/apiToken").isMissingNode()).isTrue();
        assertThat(result.extras().at("/nested/safe").asText()).isEqualTo("ok");
        assertThat(result.extras().at("/items/0/authorization").isMissingNode()).isTrue();
        assertThat(result.extras().at("/items/0/name").asText()).isEqualTo("asset");
    }

    @Test
    void masksSensitiveErrorText() {
        MediaProviderResult result = parser.parse(
                "{\"errorMessage\":\"/error\"}",
                400,
                "{\"error\":\"api_key=top-secret\"}",
                "https://provider.example/jobs",
                "{}");

        assertThat(result.errorMessage()).isEqualTo("上游返回了不可展示的错误信息");
    }

    @Test
    void redactsNestedCredentialsWhenRootIsArray() {
        MediaProviderResult result = parser.parse(
                "{\"providerTaskId\":\"/0/id\",\"status\":\"/0/status\",\"statusMap\":{\"done\":\"SUCCEEDED\"}}",
                200,
                "[{\"id\":\"job-1\",\"status\":\"done\",\"nested\":{\"apiToken\":\"secret\",\"safe\":\"ok\"},\"note\":\"sk-live-abcdef\"}]",
                "https://provider.example/jobs?api_key=sk-live-abcdef",
                "{\"Authorization\":\"Bearer sk-live-abcdef\"}",
                "sk-live-abcdef");

        assertThat(result.extras().at("/value/0/nested/apiToken").isMissingNode()).isTrue();
        assertThat(result.extras().at("/value/0/nested/safe").asText()).isEqualTo("ok");
        assertThat(result.extras().toString()).doesNotContain("sk-live-abcdef");
        assertThat(result.extras().at("/value/0/note").asText()).isEqualTo("***");
        assertThat(result.requestUrl()).isEqualTo("https://provider.example/jobs");
        assertThat(result.sanitizedRequestBody()).isEqualTo("{}");
        assertThat(result.sanitizedRequestBody()).doesNotContain("sk-live-abcdef");
    }

    @Test
    void masksCredentialValuesEvenWithoutSensitiveFieldNames() {
        MediaProviderResult result = parser.parse(
                "{\"providerTaskId\":\"/id\",\"status\":\"/status\",\"statusMap\":{\"done\":\"SUCCEEDED\"},\"errorCode\":\"/code\",\"errorMessage\":\"/message\"}",
                200,
                "{\"id\":\"job-1\",\"status\":\"done\",\"echo\":\"please retry with sk-live-abcdef\",\"code\":\"E_sk-live-abcdef\",\"message\":\"invalid sk-live-abcdef\"}",
                "https://provider.example/jobs",
                "{}",
                "sk-live-abcdef");

        assertThat(result.extras().at("/echo").asText()).isEqualTo("please retry with ***");
        assertThat(result.errorCode()).isEqualTo("PROVIDER_ERROR");
        assertThat(result.errorMessage()).isEqualTo("上游返回了不可展示的错误信息");
        assertThat(result.extras().toString()).doesNotContain("sk-live-abcdef");
        assertThat(result.errorCode()).doesNotContain("sk-live-abcdef");
        assertThat(result.errorMessage()).doesNotContain("sk-live-abcdef");
    }

    @Test
    void clipsMappedIdentifiersToDatabaseColumnLimits() {
        String longId = "id-" + "a".repeat(200);
        String longStatus = "done-" + "b".repeat(80);
        String longMime = "image/" + "c".repeat(200);
        MediaProviderResult result = parser.parse(
                "{\"providerTaskId\":\"/id\",\"status\":\"/status\",\"statusMap\":{\"" + longStatus + "\":\"SUCCEEDED\"},\"assetUrl\":\"/url\",\"assetMimeType\":\"/mime\"}",
                200,
                "{\"id\":\"" + longId + "\",\"status\":\"" + longStatus + "\",\"url\":\"https://cdn.example.com/a.png\",\"mime\":\"" + longMime + "\"}",
                "https://provider.example/jobs",
                "{}");

        assertThat(result.providerTaskId()).hasSize(128);
        assertThat(result.providerStatus()).hasSize(64);
        assertThat(result.assets()).hasSize(1);
        assertThat(result.assets().get(0).mimeType()).hasSize(128);
        assertThat(result.mappedStatus()).isEqualTo("SUCCEEDED");
    }

    @Test
    void stripsQueryAndFragmentFromRequestUrlEvenWhenNamesAreNotSensitive() {
        MediaProviderResult result = parser.parse(
                "{}",
                200,
                "{\"ok\":true}",
                "https://provider.example/jobs?sig=opaque-secret#frag",
                "{\"prompt\":\"a cat\"}");

        assertThat(result.requestUrl()).isEqualTo("https://provider.example/jobs");
        assertThat(result.requestUrl()).doesNotContain("opaque-secret");
        assertThat(result.sanitizedRequestBody()).isEqualTo("{}");
        assertThat(result.sanitizedRequestBody()).doesNotContain("a cat");
    }
}
