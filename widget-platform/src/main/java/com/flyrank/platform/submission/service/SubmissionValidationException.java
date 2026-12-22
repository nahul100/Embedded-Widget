package com.flyrank.platform.submission.service;

public class SubmissionValidationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SubmissionValidationException(String message) {
        super(message);
    }
}
