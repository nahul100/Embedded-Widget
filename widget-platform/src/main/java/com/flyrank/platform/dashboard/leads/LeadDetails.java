package com.flyrank.platform.dashboard.leads;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record LeadDetails(
        UUID id,
        OffsetDateTime submittedAt,
        String submissionStatus,
        UUID widgetId,
        String widgetName,
        String customerPhone,
        String analysisStatus,
        String category,
        String intent,
        String summary,
        String priority,
        List<LeadField> fields) {
}
