package com.flyrank.platform.submission.service;

public class WidgetUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public WidgetUnavailableException() {
        super("Widget is unavailable");
    }
}
