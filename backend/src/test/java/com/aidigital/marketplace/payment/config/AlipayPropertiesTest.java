package com.aidigital.marketplace.payment.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AlipayPropertiesTest {

    @Test
    void returnUrlGoesToPayPage() {
        AlipayProperties properties = new AlipayProperties();
        properties.setReturnUrlBase("https://kizuhlab.club/");
        assertThat(properties.returnUrl(12L)).isEqualTo("https://kizuhlab.club/orders/12/pay?from=alipay");
    }

    @Test
    void notifyUrlUsesExplicitValue() {
        AlipayProperties properties = new AlipayProperties();
        properties.setReturnUrlBase("https://kizuhlab.club");
        properties.setNotifyUrl("https://kizuhlab.club/api/v1/payments/notify/alipay");
        assertThat(properties.notifyUrlOrDefault())
                .isEqualTo("https://kizuhlab.club/api/v1/payments/notify/alipay");
    }

    @Test
    void notifyUrlDefaultsFromReturnBase() {
        AlipayProperties properties = new AlipayProperties();
        properties.setReturnUrlBase("https://kizuhlab.club/");
        assertThat(properties.notifyUrlOrDefault())
                .isEqualTo("https://kizuhlab.club/api/v1/payments/notify/alipay");
    }
}

