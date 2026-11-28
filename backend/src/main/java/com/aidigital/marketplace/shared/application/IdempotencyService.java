package com.aidigital.marketplace.shared.application;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Supplier;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aidigital.marketplace.shared.infrastructure.entity.IdempotencyEntity;
import com.aidigital.marketplace.shared.infrastructure.mapper.IdempotencyMapper;
import com.aidigital.marketplace.shared.web.ApiException;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

@Service
public class IdempotencyService {

    private final IdempotencyMapper mapper;
    private final ObjectMapper objectMapper;

    public IdempotencyService(IdempotencyMapper mapper, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
    }

    public String hashBody(Object body) {
        try {
            byte[] json = objectMapper.writeValueAsBytes(body == null ? "" : body);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(json));
        } catch (JsonProcessingException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Transactional
    public <T> T run(String key, Object requestBody, Class<T> type, Supplier<T> action) {
        return run(key, null, null, null, requestBody, type, action);
    }

    @Transactional
    public <T> T run(
            String key, String operation, Long userId, Long targetId, Object requestBody, Class<T> type, Supplier<T> action) {
        String rawKey = key;
        String normalizedKey = normalizeClientKey(key);
        String scoped = scope(normalizedKey, operation, userId, targetId);
        if (scoped == null || scoped.isBlank()) {
            return action.get();
        }
        key = scoped;
        String hash = hashBody(requestBody);
        IdempotencyEntity existing = mapper.selectOne(
                new LambdaQueryWrapper<IdempotencyEntity>().eq(IdempotencyEntity::getIdempotencyKey, key));
        if (existing != null) {
            return replay(existing, hash, type);
        }
        if (operation != null && userId != null) {
            existing = findLegacy(normalizedKey, operation, userId, targetId);
            if (existing == null && !normalizedKey.equals(rawKey)) {
                existing = findLegacy(rawKey, operation, userId, targetId);
            }
            if (existing != null) {
                return replay(existing, hash, type);
            }
        }
        IdempotencyEntity record = new IdempotencyEntity();
        record.setIdempotencyKey(key);
        record.setRequestHash(hash);
        record.setStatus("IN_PROGRESS");
        record.setCreatedAt(LocalDateTime.now());
        try {
            mapper.insert(record);
        } catch (DuplicateKeyException ex) {
            IdempotencyEntity raced = mapper.selectOne(
                    new LambdaQueryWrapper<IdempotencyEntity>().eq(IdempotencyEntity::getIdempotencyKey, key));
            return replay(raced, hash, type);
        }
        try {
            T result = action.get();
            record.setStatus("SUCCEEDED");
            record.setResponseBody(objectMapper.writeValueAsString(result));
            mapper.updateById(record);
            return result;
        } catch (RuntimeException ex) {
            mapper.deleteById(record.getId());
            throw ex;
        } catch (JsonProcessingException ex) {
            mapper.deleteById(record.getId());
            throw new IllegalStateException(ex);
        }
    }

    private String scope(String key, String operation, Long userId, Long targetId) {
        if (key == null) {
            return null;
        }
        if (operation == null || userId == null) {
            return key.length() <= 64 ? key : hashBody(key);
        }
        return hashBody(List.of(userId, operation, targetId == null ? 0L : targetId, key));
    }

    private IdempotencyEntity findLegacy(String key, String operation, Long userId, Long targetId) {
        String legacyKey = userId + ":" + operation + ":" + (targetId == null ? "0" : targetId) + ":" + key;
        if (legacyKey.codePointCount(0, legacyKey.length()) > 64) {
            return null;
        }
        return mapper.selectOne(new LambdaQueryWrapper<IdempotencyEntity>()
                .eq(IdempotencyEntity::getIdempotencyKey, legacyKey));
    }

    /** ASCII spaces at the edges are permitted; controls and other whitespace are not. */
    public static String normalizeClientKey(String key) {
        if (key == null) {
            return null;
        }
        if (key.codePoints().anyMatch(cp -> Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT)) {
            throw invalidKey();
        }
        int start = 0;
        int end = key.length();
        while (start < end && key.charAt(start) == ' ') start++;
        while (end > start && key.charAt(end - 1) == ' ') end--;
        String normalized = key.substring(start, end);
        if (normalized.isEmpty()) {
            return null;
        }
        if (normalized.codePointCount(0, normalized.length()) > 128
                || normalized.codePoints().anyMatch(cp -> Character.isWhitespace(cp) || Character.isSpaceChar(cp))) {
            throw invalidKey();
        }
        return normalized;
    }

    private static ApiException invalidKey() {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_INVALID", "幂等键格式或长度无效");
    }

    private <T> T replay(IdempotencyEntity existing, String hash, Class<T> type) {
        if (existing == null) {
            throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_IN_PROGRESS", "相同请求正在处理");
        }
        if (!existing.getRequestHash().equals(hash)) {
            throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED", "幂等键已用于不同请求");
        }
        if ("IN_PROGRESS".equals(existing.getStatus()) || existing.getResponseBody() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_IN_PROGRESS", "相同请求正在处理");
        }
        try {
            return objectMapper.readValue(existing.getResponseBody(), type);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
