package com.flyrank.platform.submission.service;

public class SubmissionConflictException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SubmissionConflictException() {
        super("Idempotency key was already used with a different submission");
    }
}
