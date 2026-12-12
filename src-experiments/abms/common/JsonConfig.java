package abms.common;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

/**
 * JSON loader for scenario configuration files.
 * Configuration files live under {@code resources/config/<scenario>/}; values are
 * read explicitly by the scenario boot class so the JSON schema stays scenario-specific.
 */
public final class JsonConfig {
    private final JSONObject root;
    private final String path;

    public JsonConfig(JSONObject root, String path) {
        this.root = root;
        this.path = path;
    }

    private static final JsonMapper JSON5_MAPPER = JsonMapper.builder()
            .enable(JsonReadFeature.ALLOW_JAVA_COMMENTS)
            .enable(JsonReadFeature.ALLOW_TRAILING_COMMA)
            .enable(JsonReadFeature.ALLOW_SINGLE_QUOTES)
            .enable(JsonReadFeature.ALLOW_UNQUOTED_FIELD_NAMES)
            .enable(JsonReadFeature.ALLOW_NON_NUMERIC_NUMBERS)
            .build();

    public static JsonConfig load(String path) {
        JSONParser parser = new JSONParser();
        try {
            JsonNode tree = JSON5_MAPPER.readTree(new File(path));
            if (tree == null || !tree.isObject())
                throw new IllegalArgumentException("Top-level JSON must be an object: " + path);
            String strictJson = JSON5_MAPPER.writeValueAsString(tree);
            Object parsed = parser.parse(strictJson);
            if (!(parsed instanceof JSONObject))
                throw new IllegalArgumentException("Top-level JSON must be an object: " + path);
            return new JsonConfig((JSONObject) parsed, path);
        } catch (IOException | ParseException e) {
            throw new RuntimeException("Failed to read JSON config at " + path, e);
        }
    }

    public String getPath() {
        return path;
    }

    public JSONObject raw() {
        return root;
    }

    public int getInt(String key, int fallback) {
        return getInt(root, key, fallback);
    }

    public long getLong(String key, long fallback) {
        return getLong(root, key, fallback);
    }

    public String getString(String key, String fallback) {
        Object v = root.get(key);
        return v == null ? fallback : v.toString();
    }

    public double getDouble(String key, double fallback) {
        Object v = root.get(key);
        if (v == null) return fallback;
        if (v instanceof Number) return ((Number) v).doubleValue();
        return Double.parseDouble(v.toString());
    }

    public JSONObject getObject(String key) {
        Object v = root.get(key);
        return v instanceof JSONObject ? (JSONObject) v : null;
    }

    public List<String> getStringList(String key) {
        Object v = root.get(key);
        List<String> result = new ArrayList<>();
        if (v instanceof JSONArray)
            for (Object item : (JSONArray) v)
                if (item != null) result.add(item.toString());
        return result;
    }

    public List<JSONObject> getObjectList(String key) {
        Object v = root.get(key);
        List<JSONObject> result = new ArrayList<>();
        if (v instanceof JSONArray)
            for (Object item : (JSONArray) v)
                if (item instanceof JSONObject) result.add((JSONObject) item);
        return result;
    }

    public static int getInt(JSONObject json, String key, int fallback) {
        Object v = json == null ? null : json.get(key);
        if (v == null) return fallback;
        if (v instanceof Number) return ((Number) v).intValue();
        return Integer.parseInt(v.toString());
    }

    public static long getLong(JSONObject json, String key, long fallback) {
        Object v = json == null ? null : json.get(key);
        if (v == null) return fallback;
        if (v instanceof Number) return ((Number) v).longValue();
        return Long.parseLong(v.toString());
    }

    public static String getString(JSONObject json, String key, String fallback) {
        Object v = json == null ? null : json.get(key);
        return v == null ? fallback : v.toString();
    }

    public static double getDouble(JSONObject json, String key, double fallback) {
        Object v = json == null ? null : json.get(key);
        if (v == null) return fallback;
        if (v instanceof Number) return ((Number) v).doubleValue();
        return Double.parseDouble(v.toString());
    }

    public static void appendCliParams(StringBuilder a, JSONObject params) {
        if (params == null)
            return;
        for (Object key : params.keySet())
            a.append(' ').append(key).append(':').append(toCliValue(key.toString(), params.get(key)));
    }

    private static String toCliValue(String key, Object value) {
        if (!(value instanceof JSONArray))
            return String.valueOf(value);
        String separator = key.endsWith("List") ? "|" : ",";
        List<String> items = new ArrayList<>();
        for (Object item : (JSONArray) value)
            items.add(item instanceof JSONArray ? toCliValue("", item) : String.valueOf(item));
        return String.join(separator, items);
    }

    public static List<String> getStringList(JSONObject json, String key) {
        Object v = json == null ? null : json.get(key);
        List<String> result = new ArrayList<>();
        if (v instanceof JSONArray)
            for (Object item : (JSONArray) v)
                if (item != null) result.add(item.toString());
        return result;
    }
}
