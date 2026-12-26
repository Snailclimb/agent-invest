package com.agentinvest.agent.util;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;

/**
 * JSON 工具类
 * 提供 JSON 序列化/反序列化的统一入口
 */
@Slf4j
public final class JsonUtils {

    private static final ObjectMapper OBJECT_MAPPER;

    static {
        OBJECT_MAPPER = new ObjectMapper();
        OBJECT_MAPPER.registerModule(new JavaTimeModule());
        // 与 JacksonConfig Bean 保持一致：日期序列化为 ISO 格式而非时间戳
        OBJECT_MAPPER.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        // 与 JacksonConfig Bean 保持一致：忽略未知属性，避免反序列化失败
        OBJECT_MAPPER.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    private JsonUtils() {
        // 工具类禁止实例化
    }

    /**
     * 对象转 JSON 字符串，失败时返回默认值
     *
     * @param object       要序列化的对象
     * @param defaultValue 失败时的默认值
     * @return JSON 字符串
     */
    public static String toJsonSilently(Object object, String defaultValue) {
        if (object == null) {
            return defaultValue;
        }
        try {
            return OBJECT_MAPPER.writeValueAsString(object);
        } catch (JsonProcessingException ex) {
            log.warn("json_serialize_failed objectType={} message={}",
                    object.getClass().getSimpleName(), ex.getMessage());
            return defaultValue;
        }
    }

    /**
     * 对象转 JSON 字符串，失败时返回 "{}"
     */
    public static String toJsonSilently(Object object) {
        return toJsonSilently(object, "{}");
    }

    /**
     * 对象转 JSON 字符串，失败时抛出异常
     */
    public static String toJson(Object object) throws JsonProcessingException {
        return OBJECT_MAPPER.writeValueAsString(object);
    }

    /**
     * JSON 字符串转对象
     */
    public static <T> T fromJson(String json, Class<T> clazz) throws JsonProcessingException {
        return OBJECT_MAPPER.readValue(json, clazz);
    }

    /**
     * JSON 字符串转对象，失败时返回 null
     */
    public static <T> T fromJsonSilently(String json, Class<T> clazz) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return OBJECT_MAPPER.readValue(json, clazz);
        } catch (JsonProcessingException ex) {
            log.warn("json_deserialize_failed targetType={} message={}",
                    clazz.getSimpleName(), ex.getMessage());
            return null;
        }
    }

    /**
     * 规范化 JSON payload
     * 如果输入不是有效的 JSON 对象/数组，则包装为 {"raw": "..."}
     */
    public static String normalizeJsonPayload(String payload) {
        if (payload == null || payload.isBlank()) {
            return "{}";
        }
        String trimmed = payload.trim();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return trimmed;
        }
        return toJsonSilently(Map.of("raw", payload));
    }

    /**
     * 获取相同配置的独立副本，避免调用方修改全局序列化行为。
     */
    public static ObjectMapper getObjectMapper() {
        return OBJECT_MAPPER.copy();
    }
}
