package com.flyrank.platform.ai.analysis;

import java.time.OffsetDateTime;
import java.util.UUID;

public record SubmissionAnalysisView(
        UUID submissionId,
        OffsetDateTime submittedAt,
        String status,
        String category,
        String intent,
        String summary,
        String priority) {
}
