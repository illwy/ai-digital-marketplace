package com.aidigital.marketplace;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.boot.test.web.client.TestRestTemplate;

import com.aidigital.marketplace.identity.application.EmailVerificationService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public final class TestAccounts {

    private TestAccounts() {}

    public static JsonNode register(
            TestRestTemplate rest,
            ObjectMapper objectMapper,
            StringRedisTemplate redis,
            String username,
            String nickname)
            throws Exception {
        String email = username + "@example.com";
        post(rest, objectMapper, "/api/v1/auth/email-code", Map.of("email", email));
        String code = redis.opsForValue().get(EmailVerificationService.CODE_KEY_PREFIX + email);
        assertThat(code).isNotBlank();
        return post(
                rest,
                objectMapper,
                "/api/v1/auth/register",
                Map.of(
                        "username", username,
                        "email", email,
                        "password", "password123",
                        "emailCode", code,
                        "nickname", nickname));
    }

    private static JsonNode post(TestRestTemplate rest, ObjectMapper objectMapper, String path, Object body)
            throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> response = rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        return objectMapper.readTree(response.getBody());
    }
}
