package com.aidigital.marketplace.generation.infrastructure.crypto;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.aidigital.marketplace.shared.web.ApiException;

@Component
public class GenerationCredentialCipher {

    public static final int MAX_SECRET_CHARS = 2048;
    private static final String PREFIX = "enc:v1:";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final byte[] AAD = "generation-provider-credential-v1".getBytes(StandardCharsets.UTF_8);
    private static final Logger log = LoggerFactory.getLogger(GenerationCredentialCipher.class);

    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    public GenerationCredentialCipher(
            @Value("${app.generation.credential-encryption-key:}") String rawKey) {
        this.key = parseKey(rawKey);
    }

    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GENERATION_PROVIDER_CREDENTIAL_REQUIRED",
                    "API Key 不能为空");
        }
        if (plaintext.length() > MAX_SECRET_CHARS) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GENERATION_PROVIDER_CREDENTIAL_TOO_LONG",
                    "API Key 过长");
        }
        SecretKey secretKey = requireKey();
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(AAD);
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] packed = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, packed, 0, iv.length);
            System.arraycopy(encrypted, 0, packed, iv.length, encrypted.length);
            return PREFIX + Base64.getEncoder().encodeToString(packed);
        } catch (Exception ex) {
            log.warn("generation provider credential encrypt failed: {}", ex.getClass().getSimpleName());
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "GENERATION_CREDENTIAL_ENCRYPTION_FAILED",
                    "供应商密钥加密失败");
        }
    }

    public String decrypt(String stored) {
        if (stored == null || stored.isBlank() || !stored.startsWith(PREFIX)) {
            throw unreadable();
        }
        SecretKey secretKey = requireKey();
        try {
            byte[] packed = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            if (packed.length < IV_LENGTH + (TAG_BITS / 8)) {
                throw unreadable();
            }
            byte[] iv = Arrays.copyOfRange(packed, 0, IV_LENGTH);
            byte[] encrypted = Arrays.copyOfRange(packed, IV_LENGTH, packed.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(AAD);
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("generation provider credential decrypt failed: {}", ex.getClass().getSimpleName());
            throw unreadable();
        }
    }

    private SecretKey requireKey() {
        if (key == null) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "GENERATION_CREDENTIAL_ENCRYPTION_UNAVAILABLE",
                    "服务器未配置供应商密钥加密主密钥");
        }
        return key;
    }

    private static ApiException unreadable() {
        return new ApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "GENERATION_PROVIDER_CREDENTIAL_UNREADABLE",
                "供应商密钥无法解密");
    }

    static SecretKey parseKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            return null;
        }
        String trimmed = rawKey.trim();
        if (trimmed.length() < 32) {
            throw new IllegalStateException("GENERATION_CREDENTIAL_ENCRYPTION_KEY must be at least 32 characters");
        }
        try {
            byte[] hashed = MessageDigest.getInstance("SHA-256").digest(trimmed.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(hashed, "AES");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("AES key derivation is unavailable", ex);
        }
    }
}
