package com.flyrank.platform.notification;

import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

@Service
public class NotificationOutboxClaimService {

    private static final String CLAIM_SQL = """
            WITH candidates AS (
                SELECT id
                FROM notification_outbox
                WHERE (status = 'pending' AND available_at <= CURRENT_TIMESTAMP AND attempts < ?)
                   OR (status = 'processing'
                       AND updated_at <= CURRENT_TIMESTAMP - (? * INTERVAL '1 second')
                       AND attempts < ?)
                ORDER BY available_at, created_at
                FOR UPDATE SKIP LOCKED
                LIMIT ?
            )
            UPDATE notification_outbox event
            SET status = 'processing', attempts = event.attempts + 1, updated_at = CURRENT_TIMESTAMP
            FROM candidates
            WHERE event.id = candidates.id
            RETURNING event.id, event.tenant_id, event.submission_id, event.event_type, event.attempts
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final int batchSize;
    private final int maxAttempts;
    private final long processingLeaseSeconds;

    public NotificationOutboxClaimService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            @Value("${app.notifications.batch-size:20}") int batchSize,
            @Value("${app.notifications.max-attempts:5}") int maxAttempts,
            @Value("${app.notifications.processing-lease-seconds:120}") long processingLeaseSeconds) {
        if (batchSize < 1 || maxAttempts < 1 || processingLeaseSeconds < 1) {
            throw new IllegalArgumentException("Notification worker settings must be positive");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
        this.processingLeaseSeconds = processingLeaseSeconds;
    }

    @Transactional
    public List<ClaimedNotification> claimBatch() {
        jdbcTemplate.update("""
                UPDATE notification_outbox
                SET status = 'failed',
                    last_error = 'Processing lease expired after maximum attempts',
                    updated_at = CURRENT_TIMESTAMP
                WHERE status = 'processing'
                  AND attempts >= ?
                  AND updated_at <= CURRENT_TIMESTAMP - (? * INTERVAL '1 second')
                """, maxAttempts, processingLeaseSeconds);

        List<ClaimRow> rows = jdbcTemplate.query(
                CLAIM_SQL,
                (resultSet, rowNumber) -> {
                    return new ClaimRow(
                            resultSet.getObject("id", UUID.class),
                            resultSet.getObject("tenant_id", UUID.class),
                            resultSet.getObject("submission_id", UUID.class),
                            resultSet.getString("event_type"),
                            resultSet.getInt("attempts"));
                },
                maxAttempts,
                processingLeaseSeconds,
                maxAttempts,
                batchSize);
        return rows.stream()
                .map(row -> new ClaimedNotification(
                        row.id(), row.tenantId(), row.submissionId(), row.eventType(), row.attempts(),
                        null, List.of(), null, null))
                .toList();
    }

    @Transactional(readOnly = true)
    public ClaimedNotification loadDetails(ClaimedNotification notification) {
        TenantNotificationSettings settings = jdbcTemplate.queryForObject(
                "SELECT name, notification_webhook_url FROM tenants WHERE id = ?",
                (resultSet, rowNumber) -> new TenantNotificationSettings(
                        resultSet.getString("name"), resultSet.getString("notification_webhook_url")),
                notification.tenantId());

        List<String> ownerEmails = jdbcTemplate.query(
                """
                SELECT u.email
                FROM tenant_memberships membership
                JOIN users u ON u.id = membership.user_id
                WHERE membership.tenant_id = ? AND membership.role = 'owner'
                ORDER BY u.email
                """,
                (resultSet, rowNumber) -> resultSet.getString(1),
                notification.tenantId());

        String payloadJson = notification.submissionId() == null ? null : jdbcTemplate.query(
                "SELECT payload::text FROM submissions WHERE tenant_id = ? AND id = ?",
                resultSet -> resultSet.next() ? resultSet.getString(1) : null,
                notification.tenantId(),
                notification.submissionId());
        if (payloadJson == null) {
            throw new IllegalStateException("Notification submission payload is unavailable");
        }

        try {
            return new ClaimedNotification(
                    notification.id(),
                    notification.tenantId(),
                    notification.submissionId(),
                    notification.eventType(),
                    notification.attempts(),
                    settings.tenantName(),
                    List.copyOf(ownerEmails),
                    settings.webhookUrl(),
                    objectMapper.readTree(payloadJson));
        } catch (Exception exception) {
            throw new IllegalStateException("Notification submission payload is invalid");
        }
    }

    private record TenantNotificationSettings(String tenantName, String webhookUrl) {
    }

    private record ClaimRow(UUID id, UUID tenantId, UUID submissionId, String eventType, int attempts) {
    }
}
