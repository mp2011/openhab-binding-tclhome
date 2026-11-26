package org.openhab.binding.tclhome.internal.handler;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Mapping between TCL Split AC shadow properties and binding values.
 * Ported from the Home Assistant integration (tcl_device_spit_ac.py, device_enums.py, select.py, switch.py).
 */
public final class SplitAcProtocol {

    private SplitAcProtocol() {
    }

    // ---- work mode (workMode) -----------------------------------------------------------------
    // Split AC supports all five modes, so the index order is AUTO, COOL, DRY, FAN, HEAT
    public static final String[] MODES = { "AUTO", "COOL", "DRY", "FAN", "HEAT" };

    public static String modeFromValue(int v) {
        return v >= 0 && v < MODES.length ? MODES[v] : null;
    }

    public static int modeToValue(String mode) {
        for (int i = 0; i < MODES.length; i++) {
            if (MODES[i].equalsIgnoreCase(mode)) {
                return i;
            }
        }
        return -1;
    }

    /** Extra properties the app sends together with a mode change (handle_split_ac_mode_change). */
    public static void applyModeChange(JsonObject desired, String mode, JsonObject state, Set<Integer> caps) {
        desired.addProperty("workMode", modeToValue(mode));
        if (state.has("turbo")) {
            desired.addProperty("turbo", 0);
            desired.addProperty("ECO", 0);
        }
        if (caps.contains(21)) {
            desired.addProperty("eightAddHot", 0);
        }
        boolean dry = "DRY".equalsIgnoreCase(mode);
        if (state.has("windSpeed7Gear")) {
            desired.addProperty("windSpeedAutoSwitch", dry ? 0 : 1);
            desired.addProperty("windSpeed7Gear", dry ? 2 : 0);
        }
        // in dehumidification the fan speed is forced to low, otherwise back to auto
        desired.addProperty("windSpeed", dry ? 2 : 0);
    }

    // ---- fan speed (windSpeed + turbo + silenceSwitch) ----------------------------------------
    public static String fanSpeedFromState(int windSpeed, int turbo, int silence) {
        switch (windSpeed) {
            case 6:
                return turbo == 1 ? "STRONG" : "HIGH";
            case 5:
                return "MID_HIGH";
            case 4:
                return "MEDIUM";
            case 3:
                return "MID_LOW";
            case 2:
                return silence == 1 ? "MUTE" : "LOW";
            default:
                return "AUTO";
        }
    }

    public static boolean applyFanSpeed(JsonObject desired, String speed) {
        int windSpeed;
        int turbo = 0;
        int silence = 0;
        switch (speed.toUpperCase()) {
            case "STRONG":
                windSpeed = 6;
                turbo = 1;
                break;
            case "HIGH":
                windSpeed = 6;
                break;
            case "MID_HIGH":
                windSpeed = 5;
                break;
            case "MEDIUM":
                windSpeed = 4;
                break;
            case "MID_LOW":
                windSpeed = 3;
                break;
            case "LOW":
                windSpeed = 2;
                break;
            case "MUTE":
                windSpeed = 2;
                silence = 1;
                break;
            case "AUTO":
                windSpeed = 0;
                break;
            default:
                return false;
        }
        desired.addProperty("highTemperatureWind", 0);
        desired.addProperty("turbo", turbo);
        desired.addProperty("silenceSwitch", silence);
        desired.addProperty("windSpeed", windSpeed);
        return true;
    }

    // ---- 7 gear fan speed (windSpeed7Gear + windSpeedAutoSwitch) -------------------------------
    public static String fanSpeed7FromState(int gear) {
        if (gear >= 1 && gear <= 6) {
            return Integer.toString(gear);
        }
        return gear == 7 ? "TURBO" : "AUTO";
    }

    public static boolean applyFanSpeed7(JsonObject desired, String speed) {
        String s = speed.toUpperCase();
        int gear;
        if ("AUTO".equals(s)) {
            gear = 0;
        } else if ("TURBO".equals(s)) {
            gear = 7;
        } else {
            try {
                gear = Integer.parseInt(s);
            } catch (NumberFormatException e) {
                return false;
            }
            if (gear < 1 || gear > 6) {
                return false;
            }
        }
        desired.addProperty("windSpeedAutoSwitch", gear == 0 ? 1 : 0);
        desired.addProperty("windSpeed7Gear", gear);
        return true;
    }

    // ---- vertical / horizontal air direction -------------------------------------------------
    public static final Map<String, Integer> VERTICAL = new LinkedHashMap<>();
    public static final Map<String, Integer> HORIZONTAL = new LinkedHashMap<>();
    static {
        VERTICAL.put("SWING", 1);
        VERTICAL.put("SWING_UP", 2);
        VERTICAL.put("SWING_DOWN", 3);
        VERTICAL.put("NOT_SET", 8);
        VERTICAL.put("TOP", 9);
        VERTICAL.put("UPPER", 10);
        VERTICAL.put("MIDDLE", 11);
        VERTICAL.put("LOWER", 12);
        VERTICAL.put("BOTTOM", 13);

        HORIZONTAL.put("SWING", 1);
        HORIZONTAL.put("SWING_LEFT", 2);
        HORIZONTAL.put("SWING_MIDDLE", 3);
        HORIZONTAL.put("SWING_RIGHT", 4);
        HORIZONTAL.put("NOT_SET", 8);
        HORIZONTAL.put("LEFT", 9);
        HORIZONTAL.put("CENTER_LEFT", 10);
        HORIZONTAL.put("MIDDLE", 11);
        HORIZONTAL.put("CENTER_RIGHT", 12);
        HORIZONTAL.put("RIGHT", 13);
    }

    public static String keyForValue(Map<String, Integer> map, int value) {
        for (Map.Entry<String, Integer> e : map.entrySet()) {
            if (e.getValue() == value) {
                return e.getKey();
            }
        }
        return null;
    }

    /**
     * @param vertical true for up/down, false for left/right
     */
    public static boolean applyDirection(JsonObject desired, String option, boolean vertical, JsonObject state) {
        Integer value = (vertical ? VERTICAL : HORIZONTAL).get(option.toUpperCase());
        if (value == null) {
            return false;
        }
        desired.addProperty(vertical ? "verticalDirection" : "horizontalDirection", value);
        boolean hasSwingSwitch = state.has("verticalSwitch") && state.has("horizontalSwitch");
        if (hasSwingSwitch) {
            boolean swinging = value >= 1 && value <= 4;
            desired.addProperty(vertical ? "verticalSwitch" : "horizontalSwitch", swinging ? 1 : 0);
        }
        return true;
    }

    // ---- sleep / generator / fresh air --------------------------------------------------------
    public static final String[] SLEEP = { "OFF", "STANDARD", "ELDERLY", "CHILD" };
    public static final String[] GENERATOR = { "NONE", "L1", "L2", "L3" };
    public static final String[] FRESH_AIR = { "AUTO", "1", "2", "3" };

    public static String indexed(String[] values, int v) {
        return v >= 0 && v < values.length ? values[v] : null;
    }

    public static int indexOf(String[] values, String option) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equalsIgnoreCase(option)) {
                return i;
            }
        }
        return -1;
    }

    // ---- misc ---------------------------------------------------------------------------------
    public static Set<Integer> capabilities(JsonObject reported) {
        java.util.HashSet<Integer> caps = new java.util.HashSet<>();
        JsonElement e = reported.get("capabilities");
        if (e != null && e.isJsonArray()) {
            JsonArray arr = e.getAsJsonArray();
            for (JsonElement c : arr) {
                try {
                    caps.add(c.getAsInt());
                } catch (RuntimeException ignore) {
                    // ignore non numeric capability
                }
            }
        }
        return caps;
    }

    public static int celsiusToFahrenheit(int celsius) {
        return (int) Math.round(celsius * 9.0 / 5.0 + 32);
    }
}
