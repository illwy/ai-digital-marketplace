package com.aidigital.marketplace.generation.infrastructure.adapter;

import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.crypto.GenerationCredentialCipher;
import com.aidigital.marketplace.shared.web.ApiException;

@Component
public class ProviderCredentialResolver {

    private static final String RESERVED_CREDENTIAL_ENV_NAME = "GENERATION_CREDENTIAL_ENCRYPTION_KEY";

    private final Environment environment;
    private final GenerationCredentialCipher credentialCipher;

    public ProviderCredentialResolver(Environment environment, GenerationCredentialCipher credentialCipher) {
        this.environment = environment;
        this.credentialCipher = credentialCipher;
    }

    public String resolve(GenerationProviderEntity provider) {
        if (provider.getAuthType() == null || "NONE".equals(provider.getAuthType())) {
            return "";
        }
        String envName = provider.getCredentialEnvName();
        rejectReservedCredentialEnvName(envName);
        String stored = provider.getCredentialCiphertext();
        if (stored != null && !stored.isBlank()) {
            return credentialCipher.decrypt(stored);
        }
        if (envName == null || envName.isBlank()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROVIDER_CREDENTIAL_MISSING", "供应商未配置密钥环境变量");
        }
        if (!envName.startsWith("GENERATION_") || !envName.equals(envName.toUpperCase()) || !envName.matches("GENERATION_[A-Z0-9_]+")) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROVIDER_CREDENTIAL_ENV_INVALID", "密钥环境变量名必须是 GENERATION_ 前缀");
        }
        String value = environment.getProperty(envName);
        if (value == null || value.isBlank()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "GENERATION_PROVIDER_NOT_CONFIGURED", "供应商密钥未配置");
        }
        return value;
    }

    private static void rejectReservedCredentialEnvName(String envName) {
        if (RESERVED_CREDENTIAL_ENV_NAME.equals(envName)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PROVIDER_CREDENTIAL_ENV_INVALID", "密钥环境变量名必须是 GENERATION_ 前缀");
        }
    }
}
