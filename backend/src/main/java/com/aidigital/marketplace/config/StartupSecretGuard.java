package com.aidigital.marketplace.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class StartupSecretGuard implements ApplicationRunner {

    private final String jwtSecret;
    private final String adminPassword;
    private final boolean sandboxPaymentEnabled;
    private final boolean sandboxCreditsEnabled;
    private final boolean isolated;
    private final boolean productionFlag;
    private final Environment environment;
    private final String generationCredentialKey;

    public StartupSecretGuard(
            @Value("${app.jwt.secret}") String jwtSecret,
            @Value("${app.admin.password:}") String adminPassword,
            @Value("${app.payment.sandbox-enabled:false}") boolean sandboxPaymentEnabled,
            @Value("${app.wallet.sandbox-credits-enabled:false}") boolean sandboxCreditsEnabled,
            @Value("${app.runtime.isolated:false}") boolean isolated,
            @Value("${app.runtime.production:false}") boolean productionFlag,
            @Value("${app.generation.credential-encryption-key:}") String generationCredentialKey,
            Environment environment) {
        this.jwtSecret = jwtSecret;
        this.adminPassword = adminPassword;
        this.sandboxPaymentEnabled = sandboxPaymentEnabled;
        this.sandboxCreditsEnabled = sandboxCreditsEnabled;
        this.isolated = isolated;
        this.productionFlag = productionFlag;
        this.generationCredentialKey = generationCredentialKey;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        SecretRules.verifyJwtSecret(jwtSecret);
        SecretRules.verifyAdminPassword(adminPassword);
        boolean production = productionFlag || environment.acceptsProfiles(Profiles.of("prod", "production"));
        SecretRules.verifySandboxFeatures(
                sandboxPaymentEnabled, sandboxCreditsEnabled, isolated, production);
        SecretRules.verifyGenerationCredentialKey(generationCredentialKey, production);
    }
}
