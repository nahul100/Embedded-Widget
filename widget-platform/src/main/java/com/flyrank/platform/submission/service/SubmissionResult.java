package com.flyrank.platform.submission.service;

import com.flyrank.platform.submission.Submission;

public record SubmissionResult(Submission submission, boolean replayed) {
}
