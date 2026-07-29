package com.mewcode.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ToolSupport {
    private ToolSupport() { }

    static String requiredString(Map<String, Object> arguments, String name) {
        Object value = arguments.get(name);
        if (value == null || String.valueOf(value).isBlank()) {
            throw new IllegalArgumentException("缺少必填字符串参数: " + name);
        }
        return String.valueOf(value);
    }

    static String optionalString(Map<String, Object> arguments, String name, String defaultValue) {
        Object value = arguments.get(name);
        return value == null || String.valueOf(value).isBlank() ? defaultValue : String.valueOf(value);
    }

    static Map<String, Object> schema(Map<String, Object> properties, String... required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.of(required));
        schema.put("additionalProperties", false);
        return schema;
    }

    static Map<String, Object> stringProperty(String description) {
        return Map.of("type", "string", "description", description);
    }
}

