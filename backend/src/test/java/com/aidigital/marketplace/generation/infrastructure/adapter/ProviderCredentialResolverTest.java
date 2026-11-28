package com.aidigital.marketplace.generation.infrastructure.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.env.Environment;

import com.aidigital.marketplace.generation.infrastructure.crypto.GenerationCredentialCipher;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.shared.web.ApiException;

@ExtendWith(MockitoExtension.class)
class ProviderCredentialResolverTest {

    private static final String SECRET = "unit-test-provider-secret";
    private static final String ENV_SECRET = "unit-test-env-secret";

    @Mock
    private Environment environment;

    private GenerationCredentialCipher cipher;
    private ProviderCredentialResolver resolver;

    @BeforeEach
    void setUp() {
        cipher = new GenerationCredentialCipher("test-generation-credential-encryption-key-32");
        resolver = new ProviderCredentialResolver(environment, cipher);
    }

    @Test
    void storedCredentialWinsAndDoesNotReadEnvironment() {
        GenerationProviderEntity provider = bearerProvider();
        provider.setCredentialCiphertext(cipher.encrypt(SECRET));
        provider.setCredentialEnvName("GENERATION_ENV_KEY");

        assertThat(resolver.resolve(provider)).isEqualTo(SECRET);
        verify(environment, never()).getProperty("GENERATION_ENV_KEY");
    }

    @Test
    void fallsBackToCredentialEnvNameWhenNothingIsStored() {
        GenerationProviderEntity provider = bearerProvider();
        provider.setCredentialEnvName("GENERATION_ENV_KEY");
        when(environment.getProperty("GENERATION_ENV_KEY")).thenReturn(ENV_SECRET);

        assertThat(resolver.resolve(provider)).isEqualTo(ENV_SECRET);
    }

    @Test
    void rejectsReservedEncryptionKeyEnvNameWithoutReadingIt() {
        GenerationProviderEntity provider = bearerProvider();
        provider.setCredentialEnvName("GENERATION_CREDENTIAL_ENCRYPTION_KEY");

        assertThatThrownBy(() -> resolver.resolve(provider))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_PROVIDER_CREDENTIAL_ENV_INVALID");
        verify(environment, never()).getProperty("GENERATION_CREDENTIAL_ENCRYPTION_KEY");
    }

    @Test
    void rejectsReservedEncryptionKeyEnvNameEvenWhenCiphertextIsPresent() {
        GenerationProviderEntity provider = bearerProvider();
        provider.setCredentialCiphertext(cipher.encrypt(SECRET));
        provider.setCredentialEnvName("GENERATION_CREDENTIAL_ENCRYPTION_KEY");

        assertThatThrownBy(() -> resolver.resolve(provider))
                .isInstanceOf(ApiException.class)
                .hasMessageNotContaining(SECRET)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_PROVIDER_CREDENTIAL_ENV_INVALID");
        verify(environment, never()).getProperty("GENERATION_CREDENTIAL_ENCRYPTION_KEY");
    }

    @Test
    void unreadableStoredCredentialDoesNotFallBack() {
        GenerationProviderEntity provider = bearerProvider();
        provider.setCredentialCiphertext("enc:v1:not-valid");
        provider.setCredentialEnvName("GENERATION_ENV_KEY");

        assertThatThrownBy(() -> resolver.resolve(provider))
                .isInstanceOf(ApiException.class)
                .hasMessageNotContaining(SECRET)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("GENERATION_PROVIDER_CREDENTIAL_UNREADABLE");
        verify(environment, never()).getProperty("GENERATION_ENV_KEY");
    }

    @Test
    void noneAuthIgnoresStoredCredential() {
        GenerationProviderEntity provider = bearerProvider();
        provider.setAuthType("NONE");
        provider.setCredentialCiphertext(cipher.encrypt(SECRET));

        assertThat(resolver.resolve(provider)).isEmpty();
    }

    private static GenerationProviderEntity bearerProvider() {
        GenerationProviderEntity provider = new GenerationProviderEntity();
        provider.setAuthType("BEARER");
        return provider;
    }
}
