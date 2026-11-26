package org.openhab.binding.tclhome.internal.config;

import org.openhab.binding.tclhome.internal.TclHomeBindingConstants;

/**
 * Configuration of the TCL Home account bridge.
 */
public class TclAccountConfiguration {
    public String username = "";
    public String password = "";
    public int refreshInterval = 60;

    // advanced
    public String loginUrl = TclHomeBindingConstants.DEFAULT_LOGIN_URL;
    public String cloudUrlsUrl = TclHomeBindingConstants.DEFAULT_CLOUD_URLS_URL;
    public String appId = TclHomeBindingConstants.DEFAULT_APP_ID;
    public String iotEndpoint = "";
}
