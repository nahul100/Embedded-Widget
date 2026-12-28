package com.flyrank.platform.dashboard.leads;

import java.time.OffsetDateTime;
import java.util.UUID;

public record LeadListItem(
        UUID id,
        OffsetDateTime submittedAt,
        String submissionStatus,
        UUID widgetId,
        String widgetName,
        String customerName,
        String customerEmail,
        String customerPhone,
        String analysisStatus,
        String category,
        String intent,
        String priority,
        String summary,
        String enquiryText) {
}
