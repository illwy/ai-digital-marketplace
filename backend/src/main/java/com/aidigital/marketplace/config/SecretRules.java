package com.aidigital.marketplace.config;

public final class SecretRules {

    private SecretRules() {}

    public static void verifyJwtSecret(String secret) {
        if (secret == null || secret.length() < 32) {
            throw new IllegalStateException("JWT_SECRET must be at least 32 characters");
        }
        String lower = secret.toLowerCase();
        if (lower.contains("change-me") || lower.contains("in-dev-only-32-chars")) {
            throw new IllegalStateException("JWT_SECRET is a placeholder; set a unique secret");
        }
    }

    public static void verifyAdminPassword(String password) {
        if (password == null || password.isBlank()) {
            return;
        }
        if (password.length() < 10) {
            throw new IllegalStateException("ADMIN_PASSWORD must be at least 10 characters");
        }
        if ("admin123456".equals(password) || "password".equalsIgnoreCase(password)) {
            throw new IllegalStateException("ADMIN_PASSWORD is a well-known default; set a unique password");
        }
    }

    public static void verifySandboxFeatures(
            boolean sandboxPaymentEnabled,
            boolean sandboxCreditsEnabled,
            boolean isolated,
            boolean production) {
        if (production && (sandboxPaymentEnabled || sandboxCreditsEnabled || isolated)) {
            throw new IllegalStateException(
                    "Sandbox/demo isolation features must be disabled in production");
        }
        if ((sandboxPaymentEnabled || sandboxCreditsEnabled) && !isolated) {
            throw new IllegalStateException(
                    "SANDBOX payment and sandbox-credits require app.runtime.isolated=true");
        }
    }

    public static void verifyGenerationCredentialKey(String key, boolean production) {
        if (key == null || key.isBlank()) {
            return;
        }
        String trimmed = key.trim();
        if (trimmed.length() < 32) {
            throw new IllegalStateException("GENERATION_CREDENTIAL_ENCRYPTION_KEY must be at least 32 characters");
        }
        if (!production) {
            return;
        }
        String lower = trimmed.toLowerCase();
        if (lower.contains("dev-only")
                || lower.contains("not-for-prod")
                || lower.contains("test-generation-credential")
                || lower.contains("replace-this-generation")) {
            throw new IllegalStateException(
                    "GENERATION_CREDENTIAL_ENCRYPTION_KEY is a placeholder; set a unique secret");
        }
    }
}
