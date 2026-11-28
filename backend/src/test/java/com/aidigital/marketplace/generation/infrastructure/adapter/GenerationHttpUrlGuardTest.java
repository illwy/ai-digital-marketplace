package com.aidigital.marketplace.generation.infrastructure.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.net.InetAddress;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import com.aidigital.marketplace.generation.config.GenerationProperties;
import com.aidigital.marketplace.shared.storage.PublicUploadStorage;

class GenerationHttpUrlGuardTest {
    @Test
    void rejectsReservedAddressesWithoutExternalDns() throws Exception {
        for (String ip : new String[] {"127.0.0.1", "10.0.0.1", "169.254.169.254", "100.64.0.1",
                "192.0.2.1", "198.18.0.1", "203.0.113.1", "240.0.0.1", "::1", "fc00::1", "fe80::1"}) {
            assertThat(GenerationHttpUrlGuard.isBlockedAddress(InetAddress.getByName(ip), false))
                    .as(ip).isTrue();
        }
        assertThat(GenerationHttpUrlGuard.isBlockedAddress(InetAddress.getByName("8.8.8.8"), false)).isFalse();
    }

    @Test
    void rejectsUnsafeSchemesAndCredentials() {
        var guard = new GenerationHttpUrlGuard(new GenerationProperties());
        for (String url : new String[] {"file:///secret", "javascript:alert(1)", "https://user:pass@127.0.0.1/x"}) {
            assertThatThrownBy(() -> guard.requireSafeHttpUrl(url)).isInstanceOf(RuntimeException.class);
        }
    }

    @Test
    void defaultsToHttpsOnlyWithoutLookingUpTheHost() {
        assertThat(new GenerationProperties().isHttpsOnly()).isTrue();
        AtomicInteger lookups = new AtomicInteger();
        var guard = new GenerationHttpUrlGuard(new GenerationProperties(), host -> {
            lookups.incrementAndGet();
            return new InetAddress[] {InetAddress.getByName("8.8.8.8")};
        });
        assertThatThrownBy(() -> guard.requireSafeHttpUrl("http://example.invalid/v1"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("HTTPS");
        assertThat(lookups).hasValue(0);
    }

    @Test
    void pinsTheResolvedAddressFromOneLookup() throws Exception {
        AtomicInteger lookups = new AtomicInteger();
        GenerationProperties properties = new GenerationProperties();
        var guard = new GenerationHttpUrlGuard(properties, host -> {
            lookups.incrementAndGet();
            assertThat(host).isEqualTo("provider.example");
            return new InetAddress[] {InetAddress.getByName("8.8.8.8")};
        });
        var pinned = guard.pin("https://provider.example/v1");
        assertThat(lookups).hasValue(1);
        assertThat(pinned.addresses()).containsExactly(InetAddress.getByName("8.8.8.8"));
        assertThat(pinned.host()).isEqualTo("provider.example");
        assertThat(pinned.uri().toString()).isEqualTo("https://provider.example/v1");
    }

    @Test
    void acceptsOnlyUnguessableLocalUploadUrlsAsAssets() {
        var guard = new GenerationHttpUrlGuard(new GenerationProperties());
        String url = PublicUploadStorage.PUBLIC_PREFIX + "a".repeat(32) + ".png";
        assertThat(guard.isSafeAssetUrl(url)).isTrue();
        assertThatThrownBy(() -> guard.requireSafeHttpUrl(url)).isInstanceOf(RuntimeException.class);
        assertThat(guard.isSafeAssetUrl("/api/v1/uploads/../secret.png")).isFalse();
        assertThat(guard.isSafeAssetUrl(PublicUploadStorage.PUBLIC_PREFIX + "a".repeat(32) + ".svg")).isFalse();
        assertThat(guard.isSafeAssetUrl("http://cdn.example/api/v1/uploads/" + "a".repeat(32) + ".png")).isFalse();
    }
}
