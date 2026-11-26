package org.openhab.binding.tclhome.internal.discovery;

import static org.openhab.binding.tclhome.internal.TclHomeBindingConstants.*;

import java.util.List;
import java.util.Map;

import org.openhab.binding.tclhome.internal.api.JsonUtil;
import org.openhab.binding.tclhome.internal.handler.TclAccountBridgeHandler;
import org.openhab.core.config.discovery.AbstractDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.thing.ThingUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;

/**
 * Discovers the air conditioners bound to a TCL Home account.
 */
public class TclDiscoveryService extends AbstractDiscoveryService {

    private final Logger logger = LoggerFactory.getLogger(TclDiscoveryService.class);
    private final TclAccountBridgeHandler bridgeHandler;

    public TclDiscoveryService(TclAccountBridgeHandler bridgeHandler) {
        super(DISCOVERABLE_THING_TYPES, 15, true);
        this.bridgeHandler = bridgeHandler;
    }

    public void activate() {
        bridgeHandler.setDevicesListener(this::onDevices);
    }

    @Override
    public void deactivate() {
        bridgeHandler.setDevicesListener(null);
        super.deactivate();
    }

    @Override
    protected void startScan() {
        onDevices(bridgeHandler.refreshDevicesNow());
    }

    private void onDevices(List<JsonObject> devices) {
        ThingUID bridgeUID = bridgeHandler.getThing().getUID();
        for (JsonObject info : devices) {
            String deviceId = TclAccountBridgeHandler.deviceIdOf(info);
            if (deviceId == null) {
                continue;
            }
            String type = JsonUtil.getString(info, "device_name", "deviceName");
            if (!isAirConditioner(type)) {
                logger.debug("Ignoring TCL device {} of unsupported type '{}'", deviceId, type);
                continue;
            }
            ThingUID uid = new ThingUID(THING_TYPE_SPLITAC, bridgeUID, deviceId.replaceAll("[^A-Za-z0-9_-]", "_"));
            String name = TclAccountBridgeHandler.nameOf(info);
            DiscoveryResult result = DiscoveryResultBuilder.create(uid).withBridge(bridgeUID)
                    .withLabel("TCL " + (type != null ? type : "AC") + " - " + name)
                    .withProperties(Map.of(PROPERTY_DEVICE_ID, deviceId, PROPERTY_DEVICE_TYPE,
                            type != null ? type : ""))
                    .withRepresentationProperty(PROPERTY_DEVICE_ID).build();
            thingDiscovered(result);
        }
    }

    /** "Split AC", "Split AC-2", "Split AC Fresh air", "Window AC", "Duct", ... */
    private static boolean isAirConditioner(String type) {
        if (type == null) {
            return false;
        }
        String t = type.toLowerCase();
        return t.contains(" ac") || t.startsWith("ac") || t.contains("duct") || t.contains("air conditioner");
    }
}
