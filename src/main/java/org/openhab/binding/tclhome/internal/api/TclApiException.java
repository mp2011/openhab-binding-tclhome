package org.openhab.binding.tclhome.internal.api;

/**
 * Error while talking to the TCL / AWS cloud.
 */
public class TclApiException extends Exception {
    private static final long serialVersionUID = 1L;

    public TclApiException(String message) {
        super(message);
    }

    public TclApiException(String message, Throwable cause) {
        super(message, cause);
    }
}
