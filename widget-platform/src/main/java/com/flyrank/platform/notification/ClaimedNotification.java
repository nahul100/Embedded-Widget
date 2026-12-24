package com.flyrank.platform.notification;

import java.util.List;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

public record ClaimedNotification(
        UUID id,
        UUID tenantId,
        UUID submissionId,
        String eventType,
        int attempts,
        String tenantName,
        List<String> ownerEmails,
        String webhookUrl,
        JsonNode submissionPayload) {
}
