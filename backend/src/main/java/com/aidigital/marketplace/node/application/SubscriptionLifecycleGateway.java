package com.aidigital.marketplace.node.application;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.aidigital.marketplace.node.config.SubscriptionGatewayProperties;

/**
 * S03 revoke for account lifecycle. DELETE lives here so the shared publish client
 * can stay untouched while another change is in progress.
 */
@Component
public class SubscriptionLifecycleGateway {
    private final SubscriptionGatewayProperties properties;
    private final Exchange exchange;

    @Autowired
    public SubscriptionLifecycleGateway(SubscriptionGatewayProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        this.properties = properties;
        this.exchange = request -> httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    }

    SubscriptionLifecycleGateway(SubscriptionGatewayProperties properties, Exchange exchange) {
        this.properties = properties;
        this.exchange = exchange;
    }

    public void revoke(Long userId, long desiredVersion, Long remoteVersion, long subscriptionVersion) {
        if (!properties.isEnabled()) {
            throw new IllegalStateException("subscription gateway is disabled");
        }
        if (properties.getInternalToken() == null || properties.getInternalToken().isBlank()) {
            throw new IllegalStateException("subscription gateway token is not configured");
        }
        URI baseUri = SubscriptionGatewayClient.validateGatewayBase(properties.getBaseUrl());
        String base = baseUri.toString().replaceAll("/+$", "");
        URI uri = URI.create(base + "/internal/v1/subscriptions/"
                + URLEncoder.encode(Long.toString(userId), StandardCharsets.UTF_8));
        String idempotencyKey = remoteVersion == null
                ? "subscription-revoke-" + userId + "-v" + desiredVersion + "-pub-" + subscriptionVersion
                : "subscription-revoke-" + userId + "-v" + desiredVersion + "-remote-" + remoteVersion + "-pub-" + subscriptionVersion;
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(15))
                .header("X-Internal-Token", properties.getInternalToken())
                .header("Idempotency-Key", idempotencyKey)
                .header("X-Subscription-Version", Long.toString(subscriptionVersion))
                .DELETE();
        if (remoteVersion != null) {
            builder.header("If-Match-Version", Long.toString(remoteVersion));
        }
        try {
            HttpResponse<String> response = exchange.send(builder.build());
            String body = response.body();
            if (body != null && body.length() > 8192) {
                throw new IllegalStateException("subscription gateway response is too large");
            }
            if (response.statusCode() == 409 && body != null && body.contains("stale subscription version")) {
                throw new SubscriptionGatewayClient.StaleSubscriptionVersionException();
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("subscription gateway returned " + response.statusCode());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("subscription gateway request interrupted", ex);
        } catch (SubscriptionGatewayClient.StaleSubscriptionVersionException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new IllegalStateException("subscription gateway request failed", ex);
        }
    }

    @FunctionalInterface
    interface Exchange {
        HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException;
    }
}
