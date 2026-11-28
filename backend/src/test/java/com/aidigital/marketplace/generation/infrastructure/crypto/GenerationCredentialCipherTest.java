package com.aidigital.marketplace.generation.infrastructure.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;

import org.junit.jupiter.api.Test;

import com.aidigital.marketplace.shared.web.ApiException;

class GenerationCredentialCipherTest {

    private static final String MASTER = "test-generation-credential-encryption-key-32";
    private static final String SECRET = "unit-test-provider-secret";

    @Test
    void roundTripUsesRandomIvAndDoesNotStorePlaintext() {
        GenerationCredentialCipher cipher = new GenerationCredentialCipher(MASTER);

        String first = cipher.encrypt(SECRET);
        String second = cipher.encrypt(SECRET);

        assertThat(first).startsWith("enc:v1:").doesNotContain(SECRET);
        assertThat(second).startsWith("enc:v1:").isNotEqualTo(first);
        assertThat(cipher.decrypt(first)).isEqualTo(SECRET);
        assertThat(cipher.decrypt(second)).isEqualTo(SECRET);
    }

    @Test
    void rejectsShortMasterKeyAndMissingMasterKey() {
        assertThatThrownBy(() -> new GenerationCredentialCipher("too-short"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32");

        GenerationCredentialCipher cipher = new GenerationCredentialCipher("  ");
        assertThatThrownBy(() -> cipher.encrypt(SECRET))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_CREDENTIAL_ENCRYPTION_UNAVAILABLE");
    }

    @Test
    void tamperOrWrongMasterDoesNotRevealPlaintext() {
        GenerationCredentialCipher cipher = new GenerationCredentialCipher(MASTER);
        String stored = cipher.encrypt(SECRET);
        byte[] raw = Base64.getDecoder().decode(stored.substring("enc:v1:".length()));
        raw[raw.length - 1] ^= 0x01;
        String tampered = "enc:v1:" + Base64.getEncoder().encodeToString(raw);

        assertThatThrownBy(() -> cipher.decrypt(tampered))
                .isInstanceOf(ApiException.class)
                .hasMessageNotContaining(SECRET)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_PROVIDER_CREDENTIAL_UNREADABLE");

        GenerationCredentialCipher other = new GenerationCredentialCipher(MASTER + "-other-master-key");
        assertThatThrownBy(() -> other.decrypt(stored))
                .isInstanceOf(ApiException.class)
                .hasMessageNotContaining(SECRET)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_PROVIDER_CREDENTIAL_UNREADABLE");
    }
}
