package org.openhab.binding.tclhome.internal;

import static org.openhab.binding.tclhome.internal.TclHomeBindingConstants.*;

import java.util.HashMap;
import java.util.Hashtable;
import java.util.Map;

import org.openhab.binding.tclhome.internal.discovery.TclDiscoveryService;
import org.openhab.binding.tclhome.internal.handler.TclAccountBridgeHandler;
import org.openhab.binding.tclhome.internal.handler.TclAcHandler;
import org.openhab.core.config.discovery.DiscoveryService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseThingHandlerFactory;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerFactory;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.component.annotations.Component;

/**
 * Creates the handlers of the TCL Home binding.
 */
@Component(configurationPid = "binding.tclhome", service = ThingHandlerFactory.class)
public class TclHomeHandlerFactory extends BaseThingHandlerFactory {

    private final Map<ThingUID, ServiceRegistration<?>> discoveryRegistrations = new HashMap<>();
    private final Map<ThingUID, TclDiscoveryService> discoveryServices = new HashMap<>();

    @Override
    public boolean supportsThingType(ThingTypeUID thingTypeUID) {
        return SUPPORTED_THING_TYPES.contains(thingTypeUID);
    }

    @Override
    protected ThingHandler createHandler(Thing thing) {
        ThingTypeUID type = thing.getThingTypeUID();
        if (THING_TYPE_ACCOUNT.equals(type)) {
            TclAccountBridgeHandler handler = new TclAccountBridgeHandler((Bridge) thing);
            registerDiscovery(handler);
            return handler;
        }
        if (THING_TYPE_SPLITAC.equals(type)) {
            return new TclAcHandler(thing);
        }
        return null;
    }

    @Override
    protected synchronized void removeHandler(ThingHandler thingHandler) {
        if (thingHandler instanceof TclAccountBridgeHandler) {
            ThingUID uid = thingHandler.getThing().getUID();
            ServiceRegistration<?> reg = discoveryRegistrations.remove(uid);
            if (reg != null) {
                reg.unregister();
            }
            TclDiscoveryService service = discoveryServices.remove(uid);
            if (service != null) {
                service.deactivate();
            }
        }
    }

    private synchronized void registerDiscovery(TclAccountBridgeHandler handler) {
        TclDiscoveryService discovery = new TclDiscoveryService(handler);
        discovery.activate();
        discoveryServices.put(handler.getThing().getUID(), discovery);
        discoveryRegistrations.put(handler.getThing().getUID(),
                bundleContext.registerService(DiscoveryService.class.getName(), discovery, new Hashtable<>()));
    }
}
