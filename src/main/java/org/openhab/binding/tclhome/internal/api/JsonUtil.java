package org.openhab.binding.tclhome.internal.api;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Small helpers to read TCL JSON payloads, which mix snake_case and camelCase keys.
 */
public final class JsonUtil {

    private JsonUtil() {
    }

    public static JsonElement get(JsonObject obj, String... keys) {
        for (String key : keys) {
            JsonElement e = obj.get(key);
            if (e != null && !e.isJsonNull()) {
                return e;
            }
        }
        return null;
    }

    public static String getString(JsonObject obj, String... keys) {
        JsonElement e = get(obj, keys);
        if (e == null) {
            return null;
        }
        return e.isJsonPrimitive() ? e.getAsString() : e.toString();
    }

    public static Integer getInt(JsonObject obj, String... keys) {
        JsonElement e = get(obj, keys);
        if (e == null || !e.isJsonPrimitive()) {
            return null;
        }
        try {
            return (int) Math.round(e.getAsDouble());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    public static Double getDouble(JsonObject obj, String... keys) {
        JsonElement e = get(obj, keys);
        if (e == null || !e.isJsonPrimitive()) {
            return null;
        }
        try {
            return e.getAsDouble();
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    public static JsonObject getObject(JsonObject obj, String... keys) {
        JsonElement e = get(obj, keys);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }
}
