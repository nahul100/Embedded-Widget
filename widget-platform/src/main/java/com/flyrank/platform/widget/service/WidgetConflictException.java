package com.flyrank.platform.widget.service;

public class WidgetConflictException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public WidgetConflictException(String message) {
        super(message);
    }

    public WidgetConflictException(String message, Throwable cause) {
        super(message, cause);
    }
}
