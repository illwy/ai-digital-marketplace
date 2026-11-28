package com.aidigital.marketplace.generation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.aidigital.marketplace.shared.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

class GenerationJsonsTest {

    private final GenerationJsons jsons = new GenerationJsons(new ObjectMapper());

    @Test
    void mergeParamsKeepsModelDefaultsAndLetsRequestOverrideScalarValues() throws Exception {
        String merged = jsons.mergeParams(
                "{\"steps\":20,\"cfg\":7.5,\"sampler\":\"euler\"}",
                Map.of("steps", 30, "seed", 42));

        JsonNode value = new ObjectMapper().readTree(merged);
        assertThat(value.get("steps").asInt()).isEqualTo(30);
        assertThat(value.get("cfg").asDouble()).isEqualTo(7.5);
        assertThat(value.get("sampler").asText()).isEqualTo("euler");
        assertThat(value.get("seed").asInt()).isEqualTo(42);
    }

    @Test
    void clippedJsonRemainsValidJson() throws Exception {
        String clipped = jsons.writeClipped(new ObjectMapper().readTree("{\"long\":\"xxxxxxxxxx\"}"), 20);

        assertThat(new ObjectMapper().readTree(clipped).get("truncated").asBoolean()).isTrue();
    }

    @Test
    void mergeParamsAllowsUpToFourReferenceImageStringsAndRejectsInvalidLists() throws Exception {
        String longUrl = "https://cdn.example.com/" + "a".repeat(700) + ".png";
        String merged = jsons.mergeParams(
                "{}",
                Map.of(
                        "image_url", longUrl,
                        "reference_images", List.of(
                                "/api/v1/uploads/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png",
                                "https://cdn.example.com/2.png")));

        JsonNode value = new ObjectMapper().readTree(merged);
        assertThat(value.get("image_url").asText()).isEqualTo(longUrl);
        assertThat(value.get("reference_images")).hasSize(2);

        assertThatThrownBy(() -> jsons.mergeParams(
                "{}",
                Map.of("reference_images", List.of("1", "2", "3", "4", "5"))))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_PARAMS_INVALID");

        assertThatThrownBy(() -> jsons.mergeParams(
                "{}",
                Map.of("other_list", List.of("a"))))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_PARAMS_INVALID");
    }
}
