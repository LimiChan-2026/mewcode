package com.mewcode.hook;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.util.Map;
import java.util.TreeMap;

/** Event data with stable JSON serialization and dotted-path lookup. */
public final class Payload {
    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    private final Map<String, Object> data;
    public Payload(Map<String, Object> data) { this.data = data == null ? Map.of() : Map.copyOf(data); }
    public String getByPath(String path) {
        Object value = data;
        for (String segment : path == null ? new String[0] : path.split("\\.")) {
            if (!(value instanceof Map<?, ?> map)) return "";
            value = map.get(segment);
            if (value == null) return "";
        }
        if (value instanceof String string) return string;
        try { return value instanceof Map<?, ?> || value instanceof Iterable<?> ? JSON.writeValueAsString(value) : String.valueOf(value); }
        catch (Exception error) { return ""; }
    }
    public String toSortedJson() {
        try { return JSON.writeValueAsString(new TreeMap<>(data)); }
        catch (Exception error) { return "{}"; }
    }
}
