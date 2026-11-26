package org.openhab.binding.tclhome.internal.api;

/**
 * Login rejected by TCL (wrong username / password, account locked, ...).
 */
public class TclAuthException extends TclApiException {
    private static final long serialVersionUID = 1L;

    public TclAuthException(String message) {
        super(message);
    }
}
