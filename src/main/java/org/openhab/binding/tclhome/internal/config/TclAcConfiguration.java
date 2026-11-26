package org.openhab.binding.tclhome.internal.config;

/**
 * Configuration of a TCL air conditioner thing.
 */
public class TclAcConfiguration {
    public String deviceId = "";
    public int minTemperature = 16;
    public int maxTemperature = 31;
    public boolean silentBeepOnPowerOn = false;
    public boolean removeUnsupportedChannels = true;
}
