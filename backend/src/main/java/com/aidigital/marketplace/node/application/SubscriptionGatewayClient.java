package com.aidigital.marketplace.node.application;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.aidigital.marketplace.node.config.SubscriptionGatewayProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@Component
public class SubscriptionGatewayClient {
    private static final Pattern VLESS = Pattern.compile("vless://([^@\"]+)@");
    private static final Pattern HY2 = Pattern.compile("(?:hysteria2|hy2)://([^@\"]+)@");

    private final ObjectMapper objectMapper;
    private final SubscriptionGatewayProperties properties;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public SubscriptionGatewayClient(ObjectMapper objectMapper, SubscriptionGatewayProperties properties) {
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public String publish(Long userId, String username, List<SubscriptionResource> resources,
            LocalDateTime expiresAt, long version) {
        if (!properties.isEnabled()) {
            throw new IllegalStateException("subscription gateway is disabled");
        }
        if (properties.getInternalToken() == null || properties.getInternalToken().isBlank()) {
            throw new IllegalStateException("subscription gateway token is not configured");
        }
        if (resources == null || resources.isEmpty()) {
            throw new IllegalStateException("subscription must contain at least one active node resource");
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("username", username);
            body.put("expires_at", expiresAt == null ? null : expiresAt.atZone(ZoneId.systemDefault())
                    .withZoneSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
            body.put("resources", resources.stream().map(resource -> {
                String vlessUuid = extract(VLESS, resource.linksJson());
                String hy2Password = extract(HY2, resource.linksJson());
                if (vlessUuid == null || hy2Password == null) {
                    throw new IllegalStateException("2S-UI resource lacks a required protocol");
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("resource_key", resource.resourceKey());
                item.put("resource_name", resource.resourceName());
                item.put("vless_uuid", vlessUuid);
                item.put("hy2_password", hy2Password);
                item.put("expires_at", resource.expiresAt() == null ? null : resource.expiresAt()
                        .atZone(ZoneId.systemDefault()).withZoneSameInstant(ZoneOffset.UTC)
                        .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
                return item;
            }).toList());
            body.put("version", version);
            body.put("status", "active");
            body.put("rotate_token", false);
            String json = objectMapper.writeValueAsString(body);
            URI baseUri = validateGatewayBase(properties.getBaseUrl());
            String base = baseUri.toString().replaceAll("/+$", "");
            URI uri = URI.create(base + "/internal/v1/subscriptions/"
                    + URLEncoder.encode(Long.toString(userId), StandardCharsets.UTF_8));
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(15))
                    .header("X-Internal-Token", properties.getInternalToken())
                    .header("Idempotency-Key", "subscription-publish-" + userId + "-" + version)
                    .header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.body() == null || response.body().length() > 8192) {
                throw new IllegalStateException("subscription gateway response is too large");
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                if (response.statusCode() == 409 && response.body() != null
                        && response.body().contains("stale subscription version")) {
                    throw new StaleSubscriptionVersionException();
                }
                throw new IllegalStateException("subscription gateway returned " + response.statusCode());
            }
            JsonNode root = objectMapper.readTree(response.body());
            String url = root.path("subscription_url").asText("");
            if (url.isBlank()) {
                throw new IllegalStateException("subscription gateway returned no URL");
            }
            validateSubscriptionUrl(url);
            return url;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("subscription gateway request interrupted", ex);
        } catch (StaleSubscriptionVersionException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("subscription gateway request failed", ex);
        }
    }

    public long currentVersion(Long userId) {
        requireConfigured();
        try {
            URI baseUri = validateGatewayBase(properties.getBaseUrl());
            String base = baseUri.toString().replaceAll("/+$", "");
            URI uri = URI.create(base + "/internal/v1/subscriptions/"
                    + URLEncoder.encode(Long.toString(userId), StandardCharsets.UTF_8));
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(10))
                    .header("X-Internal-Token", properties.getInternalToken())
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 404) {
                return 0L;
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300
                    || response.body() == null || response.body().length() > 8192) {
                throw new IllegalStateException("subscription gateway version lookup failed");
            }
            long version = objectMapper.readTree(response.body()).path("version").asLong(-1L);
            if (version < 0) {
                throw new IllegalStateException("subscription gateway returned an invalid version");
            }
            return version;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("subscription gateway lookup interrupted", ex);
        } catch (Exception ex) {
            throw new IllegalStateException("subscription gateway version lookup failed", ex);
        }
    }

    private void requireConfigured() {
        if (!properties.isEnabled()) {
            throw new IllegalStateException("subscription gateway is disabled");
        }
        if (properties.getInternalToken() == null || properties.getInternalToken().isBlank()) {
            throw new IllegalStateException("subscription gateway token is not configured");
        }
    }

    private static String extract(Pattern pattern, String linksJson) {
        Matcher matcher = pattern.matcher(linksJson == null ? "" : linksJson);
        return matcher.find() ? matcher.group(1) : null;
    }

    static URI validateGatewayBase(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("subscription gateway base URL is empty");
        }
        URI uri;
        try {
            uri = URI.create(value.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("subscription gateway base URL is invalid");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || !"sub.k8izuh.com".equalsIgnoreCase(uri.getHost())
                || (uri.getPort() != -1 && uri.getPort() != 443)
                || uri.getUserInfo() != null
                || (uri.getPath() != null && !uri.getPath().isEmpty() && !"/".equals(uri.getPath()))
                || uri.getQuery() != null || uri.getFragment() != null) {
            throw new IllegalStateException("subscription gateway base URL is not allowlisted");
        }
        return uri;
    }

    static void validateSubscriptionUrl(String value) {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("subscription gateway returned an invalid URL");
        }
        String path = uri.getPath();
        String token = path != null && path.startsWith("/s/") ? path.substring(3) : "";
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || !"sub.k8izuh.com".equalsIgnoreCase(uri.getHost())
                || (uri.getPort() != -1 && uri.getPort() != 443)
                || uri.getUserInfo() != null
                || !token.matches("[A-Za-z0-9_-]{32,128}")
                || uri.getQuery() != null || uri.getFragment() != null) {
            throw new IllegalStateException("subscription gateway returned an untrusted URL");
        }
    }

    public record SubscriptionResource(String resourceKey, String resourceName, String linksJson,
            LocalDateTime expiresAt) {}

    public static final class StaleSubscriptionVersionException extends IllegalStateException {
        public StaleSubscriptionVersionException() {
            super("subscription gateway version is stale");
        }
    }
}
