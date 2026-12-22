package com.flyrank.platform.submission.service;

public class SubmissionNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SubmissionNotFoundException() {
        super("Widget not found");
    }
}
