package com.flyrank.platform.widget.service;

public class ActiveTenantRequiredException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ActiveTenantRequiredException() {
        super("Select an organization before managing widgets");
    }
}
