package com.aidigital.marketplace.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SecretRulesTest {

    @Test
    void rejectsShortOrPlaceholderJwt() {
        assertThatThrownBy(() -> SecretRules.verifyJwtSecret("short"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SecretRules.verifyJwtSecret("change-me-in-dev-only-32-chars-min-secret"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void acceptsUniqueJwt() {
        assertThatCode(() -> SecretRules.verifyJwtSecret("replace-this-dev-jwt-secret-key-min-32b"))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsWellKnownAdminPassword() {
        assertThatThrownBy(() -> SecretRules.verifyAdminPassword("admin123456"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SecretRules.verifyAdminPassword("short"))
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> SecretRules.verifyAdminPassword("")).doesNotThrowAnyException();
        assertThatCode(() -> SecretRules.verifyAdminPassword("test-admin-password")).doesNotThrowAnyException();
    }

    @Test
    void rejectsSandboxWhenNotIsolated() {
        assertThatThrownBy(() -> SecretRules.verifySandboxFeatures(true, false, false, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app.runtime.isolated=true");
        assertThatThrownBy(() -> SecretRules.verifySandboxFeatures(false, true, false, false))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsSandboxAndIsolatedInProduction() {
        assertThatThrownBy(() -> SecretRules.verifySandboxFeatures(true, false, true, true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("production");
        assertThatThrownBy(() -> SecretRules.verifySandboxFeatures(false, false, true, true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("production");
        assertThatThrownBy(() -> SecretRules.verifySandboxFeatures(false, true, false, true))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void allowsSandboxWhenIsolatedAndNotProduction() {
        assertThatCode(() -> SecretRules.verifySandboxFeatures(true, true, true, false)).doesNotThrowAnyException();
        assertThatCode(() -> SecretRules.verifySandboxFeatures(false, false, false, false)).doesNotThrowAnyException();
        assertThatCode(() -> SecretRules.verifySandboxFeatures(false, false, false, true)).doesNotThrowAnyException();
    }

    @Test
    void generationCredentialKeyIsOptionalButNotAPlaceholderInProduction() {
        assertThatCode(() -> SecretRules.verifyGenerationCredentialKey(null, true)).doesNotThrowAnyException();
        assertThatCode(() -> SecretRules.verifyGenerationCredentialKey("  ", false)).doesNotThrowAnyException();
        assertThatCode(() -> SecretRules.verifyGenerationCredentialKey(
                "dev-only-generation-credential-key-not-for-prod", false)).doesNotThrowAnyException();
        assertThatThrownBy(() -> SecretRules.verifyGenerationCredentialKey("short-key", false))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SecretRules.verifyGenerationCredentialKey(
                "dev-only-generation-credential-key-not-for-prod", true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("placeholder");
        assertThatThrownBy(() -> SecretRules.verifyGenerationCredentialKey(
                "test-generation-credential-encryption-key-32", true))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SecretRules.verifyGenerationCredentialKey(
                "replace-this-generation-credential-master-key", true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("placeholder");
        assertThatThrownBy(() -> SecretRules.verifyGenerationCredentialKey(
                "REPLACE-THIS-GENERATION-KEY-XXXXXXXXXXXX", true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("placeholder");
        assertThatCode(() -> SecretRules.verifyGenerationCredentialKey(
                "replace-this-generation-credential-master-key", false)).doesNotThrowAnyException();
        assertThatCode(() -> SecretRules.verifyGenerationCredentialKey(
                "prod-unique-generation-credential-key-32", true)).doesNotThrowAnyException();
    }
}
