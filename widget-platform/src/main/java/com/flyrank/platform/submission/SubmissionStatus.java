package com.flyrank.platform.submission;

import jakarta.persistence.EnumeratedValue;

public enum SubmissionStatus {
    RECEIVED("received"),
    PROCESSING("processing"),
    PROCESSED("processed"),
    FAILED("failed");

    @EnumeratedValue
    private final String databaseValue;

    SubmissionStatus(String databaseValue) {
        this.databaseValue = databaseValue;
    }
}
