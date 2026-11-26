package org.openhab.binding.tclhome.internal.handler;

import static org.openhab.binding.tclhome.internal.TclHomeBindingConstants.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.measure.quantity.Temperature;

import org.openhab.binding.tclhome.internal.api.JsonUtil;
import org.openhab.binding.tclhome.internal.api.TclApiException;
import org.openhab.binding.tclhome.internal.config.TclAcConfiguration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Handler for a TCL split air conditioner.
 */
public class TclAcHandler extends BaseThingHandler {

    private final Logger logger = LoggerFactory.getLogger(TclAcHandler.class);

    private TclAcConfiguration config = new TclAcConfiguration();
    /** reported state merged with delta (desired values not yet applied by the device) */
    private JsonObject state = new JsonObject();
    private Set<Integer> capabilities = Set.of();
    private boolean deviceOnline = false;
    private boolean channelsPruned = false;

    public TclAcHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void initialize() {
        config = getConfigAs(TclAcConfiguration.class);
        if (config.deviceId == null || config.deviceId.isBlank()) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR, "deviceId is required");
            return;
        }
        channelsPruned = false;
        Bridge bridge = getBridge();
        if (bridge == null) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR, "No TCL account bridge");
        } else if (bridge.getStatus() != ThingStatus.ONLINE) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_OFFLINE);
        } else {
            updateStatus(ThingStatus.UNKNOWN);
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            updateStatus(ThingStatus.UNKNOWN);
            TclAccountBridgeHandler bridge = bridgeHandler();
            if (bridge != null) {
                bridge.requestRefresh();
            }
        } else {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_OFFLINE);
        }
    }

    public String getDeviceId() {
        return config.deviceId == null ? null : config.deviceId.trim();
    }

    private TclAccountBridgeHandler bridgeHandler() {
        Bridge bridge = getBridge();
        if (bridge == null) {
            return null;
        }
        ThingHandler h = bridge.getHandler();
        return h instanceof TclAccountBridgeHandler ? (TclAccountBridgeHandler) h : null;
    }

    // ------------------------------------------------------------------------------------------
    // updates from the bridge
    // ------------------------------------------------------------------------------------------

    void onDeviceData(JsonObject info, JsonObject shadow) {
        JsonObject st = JsonUtil.getObject(shadow, "state");
        JsonObject reported = st != null ? JsonUtil.getObject(st, "reported") : null;
        if (reported == null) {
            onDeviceError("Device shadow has no reported state");
            return;
        }
        JsonObject merged = reported.deepCopy();
        JsonObject delta = JsonUtil.getObject(st, "delta");
        if (delta != null) {
            for (Map.Entry<String, JsonElement> e : delta.entrySet()) {
                merged.add(e.getKey(), e.getValue());
            }
        }
        synchronized (this) {
            state = merged;
            capabilities = SplitAcProtocol.capabilities(reported);
            deviceOnline = true;
        }
        updateProperties(info, reported);
        if (!channelsPruned && config.removeUnsupportedChannels) {
            channelsPruned = true;
            pruneUnsupportedChannels(merged);
        }
        updateStatus(ThingStatus.ONLINE);
        publishAll(merged);
    }

    void onDeviceOffline(JsonObject info) {
        deviceOnline = false;
        updateState(CHANNEL_ONLINE, OnOffType.OFF);
        updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR,
                "Device is offline in the TCL cloud");
    }

    void onDeviceMissing() {
        updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                "Device " + getDeviceId() + " not found in the TCL account");
    }

    void onDeviceError(String message) {
        updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, message);
    }

    private void updateProperties(JsonObject info, JsonObject reported) {
        Map<String, String> props = new HashMap<>(editProperties());
        put(props, PROPERTY_DEVICE_ID, getDeviceId());
        put(props, PROPERTY_DEVICE_TYPE, JsonUtil.getString(info, "device_name", "deviceName"));
        put(props, PROPERTY_PRODUCT_KEY, JsonUtil.getString(info, "product_key", "productKey"));
        put(props, Thing.PROPERTY_FIRMWARE_VERSION, JsonUtil.getString(info, "firmware_version", "firmwareVersion"));
        put(props, Thing.PROPERTY_MODEL_ID, JsonUtil.getString(info, "device_type", "deviceType"));
        put(props, Thing.PROPERTY_VENDOR, "TCL");
        JsonElement caps = reported.get("capabilities");
        if (caps != null) {
            put(props, PROPERTY_CAPABILITIES, caps.toString());
        }
        if (!props.equals(editProperties())) {
            updateProperties(props);
        }
    }

    private static void put(Map<String, String> map, String key, String value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    /** Removes channels for features the device does not report (like the HA integration feature detection). */
    private void pruneUnsupportedChannels(JsonObject st) {
        Map<String, Boolean> optional = new HashMap<>();
        optional.put(CHANNEL_ECO, st.has("ECO"));
        optional.put(CHANNEL_AI_ECO, st.has("AIECOSwitch"));
        optional.put(CHANNEL_HEAT_8C, capabilities.contains(CAPABILITY_8C_HEATING));
        optional.put(CHANNEL_GENERATOR_MODE, capabilities.contains(CAPABILITY_GENERATOR_MODE));
        optional.put(CHANNEL_FAN_SPEED, st.has("windSpeed"));
        optional.put(CHANNEL_FAN_SPEED_7, st.has("windSpeed7Gear"));
        optional.put(CHANNEL_OUTDOOR_TEMPERATURE, st.has("externalUnitTemperature"));
        optional.put(CHANNEL_TVOC_LEVEL, st.has("sensorTVOCLevel"));
        optional.put(CHANNEL_TVOC_VALUE, st.has("sensorTVOCValue"));
        optional.put(CHANNEL_FRESH_AIR, st.has("newWindSwitch"));
        optional.put(CHANNEL_FRESH_AIR_STRENGTH, st.has("newWindStrength"));
        optional.put(CHANNEL_SOFT_WIND, st.has("softWind"));
        optional.put(CHANNEL_VERTICAL_SWING, st.has("verticalDirection"));
        optional.put(CHANNEL_HORIZONTAL_SWING, st.has("horizontalDirection"));
        optional.put(CHANNEL_SLEEP_MODE, st.has("sleep"));
        optional.put(CHANNEL_HEALTH, st.has("healthy"));
        optional.put(CHANNEL_ANTI_MILDEW, st.has("antiMoldew"));
        optional.put(CHANNEL_DISPLAY, st.has("screen"));
        optional.put(CHANNEL_BEEP, st.has("beepSwitch"));
        optional.put(CHANNEL_SELF_CLEAN, st.has("selfClean"));

        List<Channel> toRemove = new ArrayList<>();
        for (Channel channel : getThing().getChannels()) {
            Boolean supported = optional.get(channel.getUID().getId());
            if (supported != null && !supported) {
                toRemove.add(channel);
            }
        }
        if (!toRemove.isEmpty()) {
            logger.debug("Removing {} unsupported channels of {}", toRemove.size(), getThing().getUID());
            updateThing(editThing().withoutChannels(toRemove).build());
        }
    }

    // ------------------------------------------------------------------------------------------
    // state -> channels
    // ------------------------------------------------------------------------------------------

    private void publishAll(JsonObject st) {
        updateState(CHANNEL_ONLINE, deviceOnline ? OnOffType.ON : OnOffType.OFF);
        onOff(CHANNEL_POWER, st, "powerSwitch");

        Integer mode = JsonUtil.getInt(st, "workMode");
        if (mode != null) {
            String m = SplitAcProtocol.modeFromValue(mode);
            updateState(CHANNEL_MODE, m != null ? new StringType(m) : UnDefType.UNDEF);
        }
        celsius(CHANNEL_TARGET_TEMPERATURE, st, "targetTemperature");
        celsius(CHANNEL_CURRENT_TEMPERATURE, st, "currentTemperature");
        celsius(CHANNEL_OUTDOOR_TEMPERATURE, st, "externalUnitTemperature");

        Integer windSpeed = JsonUtil.getInt(st, "windSpeed");
        if (windSpeed != null) {
            updateState(CHANNEL_FAN_SPEED, new StringType(SplitAcProtocol.fanSpeedFromState(windSpeed,
                    intOr(st, "turbo", 0), intOr(st, "silenceSwitch", 0))));
        }
        Integer gear = JsonUtil.getInt(st, "windSpeed7Gear");
        if (gear != null) {
            int auto = intOr(st, "windSpeedAutoSwitch", 0);
            updateState(CHANNEL_FAN_SPEED_7, new StringType(auto == 1 ? "AUTO" : SplitAcProtocol.fanSpeed7FromState(gear)));
        }
        mapped(CHANNEL_VERTICAL_SWING, st, "verticalDirection", SplitAcProtocol.VERTICAL);
        mapped(CHANNEL_HORIZONTAL_SWING, st, "horizontalDirection", SplitAcProtocol.HORIZONTAL);
        indexed(CHANNEL_SLEEP_MODE, st, "sleep", SplitAcProtocol.SLEEP);
        indexed(CHANNEL_GENERATOR_MODE, st, "generatorMode", SplitAcProtocol.GENERATOR);

        Integer strength = JsonUtil.getInt(st, "newWindStrength");
        if (strength != null) {
            int auto = intOr(st, "newWindAutoSwitch", 0);
            String v = auto == 1 ? "AUTO" : SplitAcProtocol.indexed(SplitAcProtocol.FRESH_AIR, strength);
            updateState(CHANNEL_FRESH_AIR_STRENGTH, v != null ? new StringType(v) : UnDefType.UNDEF);
        }

        onOff(CHANNEL_ECO, st, "ECO");
        onOff(CHANNEL_AI_ECO, st, "AIECOSwitch");
        onOff(CHANNEL_HEAT_8C, st, "eightAddHot");
        onOff(CHANNEL_HEALTH, st, "healthy");
        onOff(CHANNEL_ANTI_MILDEW, st, "antiMoldew");
        onOff(CHANNEL_DISPLAY, st, "screen");
        onOff(CHANNEL_BEEP, st, "beepSwitch");
        onOff(CHANNEL_SOFT_WIND, st, "softWind");
        onOff(CHANNEL_FRESH_AIR, st, "newWindSwitch");
        onOff(CHANNEL_SELF_CLEAN, st, "selfClean");

        Integer tvocLevel = JsonUtil.getInt(st, "sensorTVOCLevel");
        if (tvocLevel != null) {
            updateState(CHANNEL_TVOC_LEVEL, new DecimalType(tvocLevel));
        }
        Double tvocValue = JsonUtil.getDouble(st, "sensorTVOCValue");
        if (tvocValue != null) {
            updateState(CHANNEL_TVOC_VALUE, new DecimalType(BigDecimal.valueOf(tvocValue)));
        }
        updateState(CHANNEL_RAW_STATE, new StringType(st.toString()));
    }

    private void onOff(String channel, JsonObject st, String key) {
        Integer v = JsonUtil.getInt(st, key);
        if (v != null) {
            // softWind can carry values > 1 (wind feeling); anything non zero counts as ON
            updateState(channel, v != 0 ? OnOffType.ON : OnOffType.OFF);
        }
    }

    private void celsius(String channel, JsonObject st, String key) {
        Double v = JsonUtil.getDouble(st, key);
        if (v != null) {
            updateState(channel, new QuantityType<>(BigDecimal.valueOf(v), SIUnits.CELSIUS));
        }
    }

    private void mapped(String channel, JsonObject st, String key, Map<String, Integer> map) {
        Integer v = JsonUtil.getInt(st, key);
        if (v != null) {
            String k = SplitAcProtocol.keyForValue(map, v);
            updateState(channel, k != null ? new StringType(k) : UnDefType.UNDEF);
        }
    }

    private void indexed(String channel, JsonObject st, String key, String[] values) {
        Integer v = JsonUtil.getInt(st, key);
        if (v != null) {
            String k = SplitAcProtocol.indexed(values, v);
            updateState(channel, k != null ? new StringType(k) : UnDefType.UNDEF);
        }
    }

    private static int intOr(JsonObject st, String key, int def) {
        Integer v = JsonUtil.getInt(st, key);
        return v != null ? v : def;
    }

    // ------------------------------------------------------------------------------------------
    // commands
    // ------------------------------------------------------------------------------------------

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        TclAccountBridgeHandler bridge = bridgeHandler();
        if (bridge == null) {
            return;
        }
        if (command instanceof RefreshType) {
            bridge.requestRefresh();
            return;
        }
        JsonObject st;
        Set<Integer> caps;
        synchronized (this) {
            st = state;
            caps = capabilities;
        }
        JsonObject desired = buildDesired(channelUID.getId(), command, st, caps);
        if (desired == null || desired.size() == 0) {
            logger.debug("Command {} not supported on channel {}", command, channelUID);
            return;
        }
        String deviceId = getDeviceId();
        logger.debug("Sending to {}: {}", deviceId, desired);

        // optimistic update so the UI reacts immediately; the next poll will confirm
        synchronized (this) {
            JsonObject copy = state.deepCopy();
            for (Map.Entry<String, JsonElement> e : desired.entrySet()) {
                copy.add(e.getKey(), e.getValue());
            }
            state = copy;
            st = copy;
        }
        publishAll(st);

        scheduler.execute(() -> {
            try {
                bridge.sendDesiredState(deviceId, desired);
            } catch (TclApiException e) {
                logger.warn("Failed to send command to TCL device {}: {}", deviceId, e.getMessage());
                bridge.requestRefresh();
            }
        });
    }

    private JsonObject buildDesired(String channel, Command command, JsonObject st, Set<Integer> caps) {
        JsonObject d = new JsonObject();
        switch (channel) {
            case CHANNEL_POWER:
                if (command instanceof OnOffType) {
                    boolean on = command == OnOffType.ON;
                    d.addProperty("powerSwitch", on ? 1 : 0);
                    if (on && config.silentBeepOnPowerOn) {
                        d.addProperty("beepSwitch", 0);
                    }
                }
                break;
            case CHANNEL_MODE: {
                String mode = command.toString().toUpperCase();
                if (SplitAcProtocol.modeToValue(mode) >= 0) {
                    SplitAcProtocol.applyModeChange(d, mode, st, caps);
                }
                break;
            }
            case CHANNEL_TARGET_TEMPERATURE: {
                Integer t = toCelsius(command);
                if (t != null) {
                    int clamped = Math.max(config.minTemperature, Math.min(config.maxTemperature, t));
                    if (clamped != t) {
                        logger.info("Target temperature {} °C out of range, using {} °C", t, clamped);
                    }
                    d.addProperty("targetTemperature", clamped);
                    if (st.has("targetFahrenheitTemp")) {
                        d.addProperty("targetFahrenheitTemp", SplitAcProtocol.celsiusToFahrenheit(clamped));
                    }
                }
                break;
            }
            case CHANNEL_FAN_SPEED:
                SplitAcProtocol.applyFanSpeed(d, command.toString());
                break;
            case CHANNEL_FAN_SPEED_7:
                SplitAcProtocol.applyFanSpeed7(d, command.toString());
                break;
            case CHANNEL_VERTICAL_SWING:
                SplitAcProtocol.applyDirection(d, command.toString(), true, st);
                break;
            case CHANNEL_HORIZONTAL_SWING:
                SplitAcProtocol.applyDirection(d, command.toString(), false, st);
                break;
            case CHANNEL_SLEEP_MODE: {
                int v = SplitAcProtocol.indexOf(SplitAcProtocol.SLEEP, command.toString());
                if (v >= 0) {
                    d.addProperty("sleep", v);
                }
                break;
            }
            case CHANNEL_GENERATOR_MODE: {
                int v = SplitAcProtocol.indexOf(SplitAcProtocol.GENERATOR, command.toString());
                if (v >= 0) {
                    d.addProperty("generatorMode", v);
                }
                break;
            }
            case CHANNEL_FRESH_AIR_STRENGTH: {
                int v = SplitAcProtocol.indexOf(SplitAcProtocol.FRESH_AIR, command.toString());
                if (v >= 0) {
                    d.addProperty("newWindAutoSwitch", v == 0 ? 1 : 0);
                    d.addProperty("newWindStrength", v);
                }
                break;
            }
            case CHANNEL_ECO:
                if (command instanceof OnOffType) {
                    d.addProperty("ECO", onOff(command));
                    if (st.has("turbo") && st.has("highTemperatureWind") && st.has("silenceSwitch")) {
                        d.addProperty("highTemperatureWind", 0);
                        d.addProperty("silenceSwitch", 0);
                        d.addProperty("windSpeed", 0);
                    }
                }
                break;
            case CHANNEL_AI_ECO:
                if (command instanceof OnOffType) {
                    d.addProperty("eightAddHot", 0);
                    d.addProperty("AIECOSwitch", onOff(command));
                }
                break;
            case CHANNEL_HEAT_8C:
                simpleSwitch(d, command, "eightAddHot");
                break;
            case CHANNEL_HEALTH:
                simpleSwitch(d, command, "healthy");
                break;
            case CHANNEL_ANTI_MILDEW:
                simpleSwitch(d, command, "antiMoldew");
                break;
            case CHANNEL_DISPLAY:
                simpleSwitch(d, command, "screen");
                break;
            case CHANNEL_BEEP:
                simpleSwitch(d, command, "beepSwitch");
                break;
            case CHANNEL_SOFT_WIND:
                simpleSwitch(d, command, "softWind");
                break;
            case CHANNEL_FRESH_AIR:
                simpleSwitch(d, command, "newWindSwitch");
                break;
            case CHANNEL_SELF_CLEAN:
                if (command == OnOffType.ON) {
                    // the app turns the unit off before starting self clean
                    d.addProperty("powerSwitch", 0);
                    d.addProperty("selfClean", 1);
                } else if (command == OnOffType.OFF) {
                    d.addProperty("selfClean", 0);
                }
                break;
            default:
                break;
        }
        return d;
    }

    private static int onOff(Command command) {
        return command == OnOffType.ON ? 1 : 0;
    }

    private static void simpleSwitch(JsonObject d, Command command, String key) {
        if (command instanceof OnOffType) {
            d.addProperty(key, onOff(command));
        }
    }

    @SuppressWarnings("unchecked")
    private static Integer toCelsius(Command command) {
        if (command instanceof QuantityType) {
            QuantityType<Temperature> c = ((QuantityType<Temperature>) command).toUnit(SIUnits.CELSIUS);
            return c == null ? null : (int) Math.round(c.doubleValue());
        }
        if (command instanceof DecimalType) {
            return (int) Math.round(((DecimalType) command).doubleValue());
        }
        return null;
    }

    @Override
    protected void updateState(String channelID, State state) {
        // channels may have been removed as unsupported
        if (getThing().getChannel(channelID) != null) {
            super.updateState(channelID, state);
        }
    }
}
