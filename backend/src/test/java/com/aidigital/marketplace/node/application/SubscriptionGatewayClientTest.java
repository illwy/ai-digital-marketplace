package com.aidigital.marketplace.node.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SubscriptionGatewayClientTest {

    @Test
    void gatewayBaseMustBeThePinnedHttpsHost() {
        assertThatThrownBy(() -> SubscriptionGatewayClient.validateGatewayBase("http://sub.k8izuh.com"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SubscriptionGatewayClient.validateGatewayBase("https://evil.example"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SubscriptionGatewayClient.validateGatewayBase("https://sub.k8izuh.com:8443"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SubscriptionGatewayClient.validateGatewayBase("https://sub.k8izuh.com/proxy"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SubscriptionGatewayClient.validateGatewayBase("https://sub.k8izuh.com/?next=evil"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void subscriptionUrlMustBePinnedHttpsPathWithoutQueryOrFragment() {
        SubscriptionGatewayClient.validateSubscriptionUrl("https://sub.k8izuh.com/s/token-123456789012345678901234567890");
        assertThatThrownBy(() -> SubscriptionGatewayClient.validateSubscriptionUrl("vless://uuid@example"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SubscriptionGatewayClient.validateSubscriptionUrl("https://evil.example/s/token-123456789012345678901234567890"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SubscriptionGatewayClient.validateSubscriptionUrl("https://sub.k8izuh.com/s/token-123456789012345678901234567890?x=1"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SubscriptionGatewayClient.validateSubscriptionUrl("https://user@sub.k8izuh.com/s/token-123456789012345678901234567890"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SubscriptionGatewayClient.validateSubscriptionUrl("https://sub.k8izuh.com:8443/s/token-123456789012345678901234567890"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SubscriptionGatewayClient.validateSubscriptionUrl("https://sub.k8izuh.com/s/token/extra-123456789012345678901234"))
                .isInstanceOf(IllegalStateException.class);
    }
}
