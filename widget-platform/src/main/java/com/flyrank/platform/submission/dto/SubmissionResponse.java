package com.flyrank.platform.submission.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.flyrank.platform.submission.Submission;
import com.flyrank.platform.submission.SubmissionStatus;

public record SubmissionResponse(UUID id, SubmissionStatus status, OffsetDateTime submittedAt) {

    public static SubmissionResponse from(Submission submission) {
        return new SubmissionResponse(submission.getId(), submission.getStatus(), submission.getSubmittedAt());
    }
}
