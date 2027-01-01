package com.flyrank.platform.notification;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationOutboxStatusService {

    private final JdbcTemplate jdbcTemplate;
    private final int maxAttempts;
    private final long baseDelaySeconds;
    private final long maxDelaySeconds;

    public NotificationOutboxStatusService(
            JdbcTemplate jdbcTemplate,
            @Value("${app.notifications.max-attempts:5}") int maxAttempts,
            @Value("${app.notifications.retry-base-seconds:5}") long baseDelaySeconds,
            @Value("${app.notifications.retry-max-seconds:3600}") long maxDelaySeconds) {
        if (maxAttempts < 1 || baseDelaySeconds < 1 || maxDelaySeconds < baseDelaySeconds) {
            throw new IllegalArgumentException("Notification retry settings are invalid");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.maxAttempts = maxAttempts;
        this.baseDelaySeconds = baseDelaySeconds;
        this.maxDelaySeconds = maxDelaySeconds;
    }

    @Transactional
    public void markSent(ClaimedNotification notification) {
        int updated = jdbcTemplate.update("""
                UPDATE notification_outbox
                SET status = 'sent', sent_at = CURRENT_TIMESTAMP,
                    last_error = NULL, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND status = 'processing' AND attempts = ?
                """, notification.id(), notification.attempts());
        requireClaimedRow(updated);
    }

    @Transactional
    public void markFailed(ClaimedNotification notification, Exception failure) {
        boolean terminal = notification.attempts() >= maxAttempts;
        long delaySeconds = retryDelaySeconds(notification.attempts());
        String safeError = failure.getClass().getSimpleName();
        int updated = jdbcTemplate.update("""
                UPDATE notification_outbox
                SET status = ?, available_at = CURRENT_TIMESTAMP + (? * INTERVAL '1 second'),
                    last_error = ?, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND status = 'processing' AND attempts = ?
                """,
                terminal ? "failed" : "pending",
                delaySeconds,
                safeError,
                notification.id(),
                notification.attempts());
        requireClaimedRow(updated);
    }

    private long retryDelaySeconds(int attempts) {
        long delay = baseDelaySeconds;
        for (int attempt = 1; attempt < attempts && delay < maxDelaySeconds; attempt++) {
            delay = delay > maxDelaySeconds / 2 ? maxDelaySeconds : delay * 2;
        }
        return Math.min(delay, maxDelaySeconds);
    }

    private void requireClaimedRow(int updated) {
        if (updated != 1) {
            throw new IllegalStateException("Notification event claim was lost");
        }
    }
}
