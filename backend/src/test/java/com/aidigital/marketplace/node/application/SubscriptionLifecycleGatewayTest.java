package com.aidigital.marketplace.node.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;

import com.aidigital.marketplace.node.config.SubscriptionGatewayProperties;

class SubscriptionLifecycleGatewayTest {
    @Test
    void revokeSendsMonotonicTombstoneAndCompareAndSetHeaders() throws Exception {
        SubscriptionGatewayProperties properties = new SubscriptionGatewayProperties();
        properties.setEnabled(true);
        properties.setInternalToken("service-token");
        properties.setBaseUrl("https://sub.k8izuh.com");
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{}");
        HttpRequest[] sent = new HttpRequest[1];
        SubscriptionLifecycleGateway gateway = new SubscriptionLifecycleGateway(properties, request -> {
            sent[0] = request;
            return response;
        });

        gateway.revoke(42L, 7L, 11L, 15L);

        assertThat(sent[0].method()).isEqualTo("DELETE");
        assertThat(sent[0].headers().firstValue("X-Subscription-Version")).contains("15");
        assertThat(sent[0].headers().firstValue("If-Match-Version")).contains("11");
        assertThat(sent[0].headers().firstValue("Idempotency-Key").orElseThrow()).contains("pub-15");
        assertThat(sent[0].headers().firstValue("X-Internal-Token")).contains("service-token");
    }

    @Test
    void revokePreservesStaleVersionForRetry() throws Exception {
        SubscriptionGatewayProperties properties = new SubscriptionGatewayProperties();
        properties.setEnabled(true);
        properties.setInternalToken("service-token");
        properties.setBaseUrl("https://sub.k8izuh.com");
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(409);
        when(response.body()).thenReturn("stale subscription version");
        SubscriptionLifecycleGateway gateway = new SubscriptionLifecycleGateway(properties, request -> response);

        assertThatThrownBy(() -> gateway.revoke(42L, 7L, 11L, 15L))
                .isInstanceOf(SubscriptionGatewayClient.StaleSubscriptionVersionException.class);
    }

    @Test
    void revokeTreatsNotFoundAsFailureInsteadOfAssumingTombstoneWasStored() {
        SubscriptionGatewayProperties properties = new SubscriptionGatewayProperties();
        properties.setEnabled(true);
        properties.setInternalToken("service-token");
        properties.setBaseUrl("https://sub.k8izuh.com");
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(404);
        when(response.body()).thenReturn("not found");
        SubscriptionLifecycleGateway gateway = new SubscriptionLifecycleGateway(properties, request -> response);

        assertThatThrownBy(() -> gateway.revoke(42L, 7L, null, 15L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("404");
    }
}
