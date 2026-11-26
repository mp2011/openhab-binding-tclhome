package org.openhab.binding.tclhome.internal;

import java.util.Set;

import org.openhab.core.thing.ThingTypeUID;

/**
 * Constants shared across the TCL Home binding.
 */
public final class TclHomeBindingConstants {

    public static final String BINDING_ID = "tclhome";

    public static final ThingTypeUID THING_TYPE_ACCOUNT = new ThingTypeUID(BINDING_ID, "account");
    public static final ThingTypeUID THING_TYPE_SPLITAC = new ThingTypeUID(BINDING_ID, "splitac");

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_ACCOUNT, THING_TYPE_SPLITAC);
    public static final Set<ThingTypeUID> DISCOVERABLE_THING_TYPES = Set.of(THING_TYPE_SPLITAC);

    // TCL cloud defaults (taken from the TCL Home Android app)
    public static final String DEFAULT_LOGIN_URL = "https://pa.account.tcl.com/account/login?clientId=54148614";
    public static final String DEFAULT_CLOUD_URLS_URL = "https://prod-center.aws.tcljd.com/v3/global/cloud_url_get";
    public static final String DEFAULT_APP_ID = "wx6e1af3fa84fbe523";

    // Thing properties
    public static final String PROPERTY_DEVICE_ID = "deviceId";
    public static final String PROPERTY_DEVICE_TYPE = "deviceType";
    public static final String PROPERTY_PRODUCT_KEY = "productKey";
    public static final String PROPERTY_CAPABILITIES = "capabilities";

    // Channels
    public static final String CHANNEL_POWER = "power";
    public static final String CHANNEL_MODE = "mode";
    public static final String CHANNEL_TARGET_TEMPERATURE = "target-temperature";
    public static final String CHANNEL_CURRENT_TEMPERATURE = "current-temperature";
    public static final String CHANNEL_OUTDOOR_TEMPERATURE = "outdoor-temperature";
    public static final String CHANNEL_FAN_SPEED = "fan-speed";
    public static final String CHANNEL_FAN_SPEED_7 = "fan-speed-7";
    public static final String CHANNEL_VERTICAL_SWING = "vertical-swing";
    public static final String CHANNEL_HORIZONTAL_SWING = "horizontal-swing";
    public static final String CHANNEL_SLEEP_MODE = "sleep-mode";
    public static final String CHANNEL_ECO = "eco";
    public static final String CHANNEL_AI_ECO = "ai-eco";
    public static final String CHANNEL_HEAT_8C = "heat-8c";
    public static final String CHANNEL_HEALTH = "health";
    public static final String CHANNEL_ANTI_MILDEW = "anti-mildew";
    public static final String CHANNEL_DISPLAY = "display";
    public static final String CHANNEL_BEEP = "beep";
    public static final String CHANNEL_SOFT_WIND = "soft-wind";
    public static final String CHANNEL_FRESH_AIR = "fresh-air";
    public static final String CHANNEL_FRESH_AIR_STRENGTH = "fresh-air-strength";
    public static final String CHANNEL_GENERATOR_MODE = "generator-mode";
    public static final String CHANNEL_SELF_CLEAN = "self-clean";
    public static final String CHANNEL_TVOC_LEVEL = "tvoc-level";
    public static final String CHANNEL_TVOC_VALUE = "tvoc-value";
    public static final String CHANNEL_ONLINE = "online";
    public static final String CHANNEL_RAW_STATE = "raw-state";

    // TCL capability ids (from device shadow "capabilities")
    public static final int CAPABILITY_8C_HEATING = 21;
    public static final int CAPABILITY_GENERATOR_MODE = 23;

    private TclHomeBindingConstants() {
    }
}
