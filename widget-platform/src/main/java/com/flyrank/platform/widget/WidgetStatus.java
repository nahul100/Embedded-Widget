package com.flyrank.platform.widget;

import jakarta.persistence.EnumeratedValue;

public enum WidgetStatus {
    ACTIVE("active"),
    INACTIVE("inactive");

    @EnumeratedValue
    private final String databaseValue;

    WidgetStatus(String databaseValue) {
        this.databaseValue = databaseValue;
    }
}
