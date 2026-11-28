package com.aidigital.marketplace.generation.application;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.aidigital.marketplace.shared.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

@Component
public class GenerationJsons {

    private static final int MAX_KEYS = 20;
    private static final int MAX_STRING = 1024;
    private static final int MAX_LIST_ITEMS = 4;

    private final ObjectMapper objectMapper;

    public GenerationJsons(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String sanitizeParams(Map<String, Object> extraParams) {
        Map<String, Object> clean = new LinkedHashMap<>();
        if (extraParams != null) {
            if (extraParams.size() > MAX_KEYS) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PARAMS_TOO_LARGE", "额外参数过多");
            }
            for (Map.Entry<String, Object> entry : extraParams.entrySet()) {
                String key = entry.getKey();
                if (key == null || !key.matches("[A-Za-z0-9_]{1,64}")) {
                    throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PARAMS_INVALID", "额外参数名不合法");
                }
                if ("reference_images".equals(key) || "images".equals(key)) {
                    Object listValue = stringList(entry.getValue());
                    if (listValue != null) {
                        clean.put(key, listValue);
                    }
                    continue;
                }
                clean.put(key, scalar(entry.getValue()));
            }
        }
        return write(clean);
    }

    public String mergeParams(String defaultsJson, Map<String, Object> extraParams) {
        ObjectNode merged = readObject(defaultsJson);
        try {
            JsonNode request = objectMapper.readTree(sanitizeParams(extraParams));
            request.fields().forEachRemaining(entry -> merged.set(entry.getKey(), entry.getValue()));
            return write(merged);
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PARAMS_INVALID", "额外参数无法合并");
        }
    }

    public String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? Map.of() : value);
        } catch (Exception ex) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_JSON_INVALID", "JSON 无法序列化");
        }
    }

    public String writeClipped(JsonNode node, int maxChars) {
        String json = write(node);
        if (json.length() <= maxChars) {
            return json;
        }
        String truncated = "{\"truncated\":true}";
        return truncated.length() <= Math.max(2, maxChars) ? truncated : "{}";
    }

    public boolean isValidObjectJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return true;
        }
        try {
            JsonNode node = objectMapper.readTree(raw);
            return node != null && node.isObject();
        } catch (Exception ex) {
            return false;
        }
    }

    private Object scalar(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean || value instanceof Integer || value instanceof Long) {
            return value;
        }
        if (value instanceof Double number) {
            if (Double.isFinite(number)) return number;
        }
        if (value instanceof Float number) {
            if (Float.isFinite(number)) return number.doubleValue();
        }
        if (value instanceof String text) {
            if (text.length() > MAX_STRING) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PARAMS_INVALID", "额外参数值过长");
            }
            return text;
        }
        throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PARAMS_INVALID", "额外参数只允许字符串、数字或布尔值");
    }

    private Object stringList(Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof java.util.List<?> rawList)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PARAMS_INVALID", "参考图列表必须是字符串数组");
        }
        if (rawList.size() > MAX_LIST_ITEMS) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PARAMS_INVALID", "参考图最多 4 张");
        }
        java.util.List<String> normalized = new java.util.ArrayList<>(rawList.size());
        for (Object item : rawList) {
            if (!(item instanceof String text)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PARAMS_INVALID", "参考图地址必须是字符串");
            }
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PARAMS_INVALID", "参考图地址不能为空");
            }
            if (trimmed.length() > MAX_STRING) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_PARAMS_INVALID", "参考图地址过长");
            }
            normalized.add(trimmed);
        }
        return normalized.isEmpty() ? null : java.util.List.copyOf(normalized);
    }

    public void requireObjectJson(String raw, String code, String message) {
        if (!isValidObjectJson(raw)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
        }
        if (raw != null && !raw.isBlank()) {
            try {
                JsonNode node = objectMapper.readTree(raw);
                if (node.isObject()) {
                    Iterator<String> names = node.fieldNames();
                    int count = 0;
                    while (names.hasNext()) {
                        names.next();
                        count++;
                    }
                    if (count > 64) {
                        throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
                    }
                }
            } catch (ApiException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
            }
        }
    }

    private ObjectNode readObject(String raw) {
        if (raw == null || raw.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            JsonNode node = objectMapper.readTree(raw);
            if (!node.isObject()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_DEFAULT_PARAMS_INVALID", "默认参数必须是 JSON 对象");
            }
            return (ObjectNode) node;
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_DEFAULT_PARAMS_INVALID", "默认参数必须是 JSON 对象");
        }
    }
}
