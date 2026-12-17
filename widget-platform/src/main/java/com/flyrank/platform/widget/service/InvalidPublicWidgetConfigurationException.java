package com.flyrank.platform.widget.service;

public class InvalidPublicWidgetConfigurationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InvalidPublicWidgetConfigurationException() {
        super("Widget configuration is invalid");
    }
}
