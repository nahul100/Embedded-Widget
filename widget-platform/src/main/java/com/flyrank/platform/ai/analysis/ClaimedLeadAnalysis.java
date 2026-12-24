package com.flyrank.platform.ai.analysis;

import java.util.UUID;

public record ClaimedLeadAnalysis(UUID id, UUID tenantId, UUID submissionId, int attempts) {
}
