package com.flyrank.platform.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.notifications.worker.enabled", havingValue = "true", matchIfMissing = true)
public class NotificationOutboxWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(NotificationOutboxWorker.class);

    private final NotificationOutboxClaimService claimService;
    private final NotificationDeliveryService deliveryService;
    private final NotificationOutboxStatusService statusService;
    private final MeterRegistry meterRegistry;
    private final int maxAttempts;
    private final Counter successfulDeliveries;
    private final Counter failedDeliveries;
    private final Counter notificationRetries;

    public NotificationOutboxWorker(
            NotificationOutboxClaimService claimService,
            NotificationDeliveryService deliveryService,
            NotificationOutboxStatusService statusService,
            MeterRegistry meterRegistry,
            @Value("${app.notifications.max-attempts:5}") int maxAttempts) {
        this.claimService = claimService;
        this.deliveryService = deliveryService;
        this.statusService = statusService;
        this.meterRegistry = meterRegistry;
        this.maxAttempts = maxAttempts;
        this.successfulDeliveries = deliveryCounter(meterRegistry, "success");
        this.failedDeliveries = deliveryCounter(meterRegistry, "failure");
        this.notificationRetries = Counter.builder("platform.notifications.retries")
                .description("Notification delivery retries scheduled")
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${app.notifications.poll-interval-ms:5000}")
    public void deliverAvailableEvents() {
        try {
            for (ClaimedNotification notification : claimService.claimBatch()) {
                deliverOne(notification);
            }
        } catch (Exception exception) {
            workerOutcome("claim_failure").increment();
            LOGGER.error("Notification batch could not be claimed ({})", exception.getClass().getSimpleName());
        }
    }

    private void deliverOne(ClaimedNotification notification) {
        Timer.Sample timer = Timer.start(meterRegistry);
        String outcome = "failure";
        Exception deliveryFailure = null;
        try {
            ClaimedNotification details = claimService.loadDetails(notification);
            deliveryService.deliver(details);
            successfulDeliveries.increment();
            outcome = "success";
        } catch (Exception exception) {
            deliveryFailure = exception;
            failedDeliveries.increment();
            LOGGER.warn("Notification event {} failed ({})",
                    notification.id(), exception.getClass().getSimpleName());
        }

        if (deliveryFailure == null) {
            try {
                statusService.markSent(notification);
            } catch (Exception statusException) {
                outcome = "status_failure";
                workerOutcome("status_failure").increment();
                LOGGER.error("Notification event {} status update failed ({})",
                        notification.id(), statusException.getClass().getSimpleName());
                try {
                    statusService.markFailed(notification, statusException);
                    if (notification.attempts() < maxAttempts) {
                        notificationRetries.increment();
                    }
                } catch (Exception failedStatusException) {
                    LOGGER.error("Notification event {} status update failed ({})",
                            notification.id(), failedStatusException.getClass().getSimpleName());
                }
            }
        } else {
            try {
                statusService.markFailed(notification, deliveryFailure);
                if (notification.attempts() < maxAttempts) {
                    notificationRetries.increment();
                    outcome = "retry";
                }
            } catch (Exception statusException) {
                outcome = "status_failure";
                workerOutcome("status_failure").increment();
                LOGGER.error("Notification event {} status update failed ({})",
                        notification.id(), statusException.getClass().getSimpleName());
            }
        }
        timer.stop(Timer.builder("platform.notifications.delivery.duration")
                .tag("outcome", outcome)
                .register(meterRegistry));
    }

    private Counter deliveryCounter(MeterRegistry registry, String outcome) {
        return Counter.builder("platform.notifications.delivery")
                .description("Notification delivery outcomes")
                .tag("outcome", outcome)
                .register(registry);
    }

    private Counter workerOutcome(String outcome) {
        return Counter.builder("platform.notifications.worker")
                .description("Notification worker outcomes")
                .tag("outcome", outcome)
                .register(meterRegistry);
    }
}
