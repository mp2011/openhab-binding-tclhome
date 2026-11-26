package org.openhab.binding.tclhome.internal.handler;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.openhab.binding.tclhome.internal.api.JsonUtil;
import org.openhab.binding.tclhome.internal.api.TclApiException;
import org.openhab.binding.tclhome.internal.api.TclAuthException;
import org.openhab.binding.tclhome.internal.api.TclCloudApi;
import org.openhab.binding.tclhome.internal.config.TclAccountConfiguration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Bridge representing a TCL Home account. Polls the cloud and dispatches device state to the child handlers.
 */
public class TclAccountBridgeHandler extends BaseBridgeHandler {

    private static final int REFRESH_AFTER_COMMAND_SECONDS = 3;

    private final Logger logger = LoggerFactory.getLogger(TclAccountBridgeHandler.class);
    private final Object pollLock = new Object();

    private TclCloudApi api;
    private ScheduledFuture<?> pollJob;
    private ScheduledFuture<?> quickRefreshJob;
    private volatile List<JsonObject> devices = List.of();
    private volatile Consumer<List<JsonObject>> devicesListener;

    public TclAccountBridgeHandler(Bridge bridge) {
        super(bridge);
    }

    @Override
    public void initialize() {
        TclAccountConfiguration config = getConfigAs(TclAccountConfiguration.class);
        if (config.username == null || config.username.isBlank() || config.password == null
                || config.password.isBlank()) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "Username and password are required");
            return;
        }
        int interval = Math.max(10, config.refreshInterval);
        api = new TclCloudApi(config.username.trim(), config.password, config.loginUrl, config.cloudUrlsUrl,
                config.appId, config.iotEndpoint);
        updateStatus(ThingStatus.UNKNOWN);
        pollJob = scheduler.scheduleWithFixedDelay(this::poll, 0, interval, TimeUnit.SECONDS);
    }

    @Override
    public void dispose() {
        cancel(pollJob);
        cancel(quickRefreshJob);
        pollJob = null;
        quickRefreshJob = null;
        api = null;
        super.dispose();
    }

    private static void cancel(ScheduledFuture<?> job) {
        if (job != null) {
            job.cancel(true);
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            requestRefresh();
        }
    }

    @Override
    public void childHandlerInitialized(ThingHandler childHandler, Thing childThing) {
        // give fresh data to the new thing without waiting for the next cycle
        requestRefresh();
    }

    public List<JsonObject> getDevices() {
        return devices;
    }

    public void setDevicesListener(Consumer<List<JsonObject>> listener) {
        this.devicesListener = listener;
    }

    /** Schedules a poll shortly (debounced), e.g. after a command. */
    public synchronized void requestRefresh() {
        if (api == null) {
            return;
        }
        cancel(quickRefreshJob);
        quickRefreshJob = scheduler.schedule(this::poll, REFRESH_AFTER_COMMAND_SECONDS, TimeUnit.SECONDS);
    }

    /** Sends a desired state to the device. Blocking. */
    public void sendDesiredState(String deviceId, JsonObject desired) throws TclApiException {
        TclCloudApi localApi = api;
        if (localApi == null) {
            throw new TclApiException("Account bridge not initialized");
        }
        localApi.setDesiredState(deviceId, desired);
        requestRefresh();
    }

    /** Fetches the device list now (used by a manual discovery scan). */
    public List<JsonObject> refreshDevicesNow() {
        TclCloudApi localApi = api;
        if (localApi == null) {
            return devices;
        }
        try {
            devices = toList(localApi.getThings());
        } catch (TclApiException e) {
            logger.debug("Unable to fetch device list: {}", e.getMessage());
        }
        return devices;
    }

    private void poll() {
        TclCloudApi localApi = api;
        if (localApi == null) {
            return;
        }
        synchronized (pollLock) {
            List<JsonObject> list;
            try {
                list = toList(localApi.getThings());
            } catch (TclAuthException e) {
                localApi.invalidateAll();
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
                return;
            } catch (TclApiException e) {
                logger.debug("Polling TCL cloud failed: {}", e.getMessage());
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
                return;
            } catch (RuntimeException e) {
                logger.warn("Unexpected error while polling TCL cloud", e);
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
                return;
            }
            devices = list;
            updateStatus(ThingStatus.ONLINE);

            Consumer<List<JsonObject>> listener = devicesListener;
            if (listener != null) {
                try {
                    listener.accept(list);
                } catch (RuntimeException e) {
                    logger.debug("Discovery listener failed", e);
                }
            }

            for (Thing child : getThing().getThings()) {
                ThingHandler handler = child.getHandler();
                if (!(handler instanceof TclAcHandler)) {
                    continue;
                }
                TclAcHandler acHandler = (TclAcHandler) handler;
                String deviceId = acHandler.getDeviceId();
                if (deviceId == null || deviceId.isEmpty()) {
                    continue;
                }
                JsonObject info = findDevice(list, deviceId);
                if (info == null) {
                    acHandler.onDeviceMissing();
                    continue;
                }
                if (!isOnline(info)) {
                    acHandler.onDeviceOffline(info);
                    continue;
                }
                try {
                    JsonObject shadow = localApi.getShadow(deviceId);
                    acHandler.onDeviceData(info, shadow);
                } catch (TclApiException e) {
                    logger.debug("Reading shadow of {} failed: {}", deviceId, e.getMessage());
                    acHandler.onDeviceError(e.getMessage());
                } catch (RuntimeException e) {
                    logger.warn("Unexpected error while handling device {}", deviceId, e);
                    acHandler.onDeviceError(e.getMessage());
                }
            }
        }
    }

    private static List<JsonObject> toList(JsonArray array) {
        List<JsonObject> list = new ArrayList<>();
        for (JsonElement e : array) {
            if (e.isJsonObject()) {
                list.add(e.getAsJsonObject());
            }
        }
        return List.copyOf(list);
    }

    public static String deviceIdOf(JsonObject info) {
        return JsonUtil.getString(info, "device_id", "deviceId");
    }

    public static boolean isOnline(JsonObject info) {
        Integer online = JsonUtil.getInt(info, "is_online", "isOnline");
        return online != null && online == 1;
    }

    /** Device display name: nickname, else room label, else device type. */
    public static String nameOf(JsonObject info) {
        String name = JsonUtil.getString(info, "nick_name", "nickName");
        if (name == null) {
            String room = JsonUtil.getString(info, "room");
            if (room == null) {
                JsonElement labels = info.get("labels");
                if (labels != null && labels.isJsonArray()) {
                    for (JsonElement l : labels.getAsJsonArray()) {
                        if (l.isJsonObject() && "room".equals(JsonUtil.getString(l.getAsJsonObject(), "labelKey"))) {
                            room = JsonUtil.getString(l.getAsJsonObject(), "labelValue");
                            break;
                        }
                    }
                }
            }
            name = room;
        }
        if (name == null) {
            name = JsonUtil.getString(info, "device_name", "deviceName");
        }
        return name == null ? "TCL device" : name;
    }

    private static JsonObject findDevice(List<JsonObject> list, String deviceId) {
        for (JsonObject info : list) {
            if (deviceId.equals(deviceIdOf(info))) {
                return info;
            }
        }
        return null;
    }
}
