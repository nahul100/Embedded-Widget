package com.flyrank.platform.submission.service;

public class SubmissionRateLimitExceededException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SubmissionRateLimitExceededException() {
        super("Too many submissions. Try again later.");
    }
}
