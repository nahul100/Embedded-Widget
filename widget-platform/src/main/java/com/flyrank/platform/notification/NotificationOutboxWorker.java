package com.flyrank.platform.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class NotificationOutboxWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(NotificationOutboxWorker.class);

    private final NotificationOutboxClaimService claimService;
    private final NotificationDeliveryService deliveryService;
    private final NotificationOutboxStatusService statusService;

    public NotificationOutboxWorker(
            NotificationOutboxClaimService claimService,
            NotificationDeliveryService deliveryService,
            NotificationOutboxStatusService statusService) {
        this.claimService = claimService;
        this.deliveryService = deliveryService;
        this.statusService = statusService;
    }

    @Scheduled(fixedDelayString = "${app.notifications.poll-interval-ms:5000}")
    public void deliverAvailableEvents() {
        try {
            for (ClaimedNotification notification : claimService.claimBatch()) {
                deliverOne(notification);
            }
        } catch (Exception exception) {
            LOGGER.error("Notification batch could not be claimed ({})", exception.getClass().getSimpleName());
        }
    }

    private void deliverOne(ClaimedNotification notification) {
        try {
            ClaimedNotification details = claimService.loadDetails(notification);
            deliveryService.deliver(details);
            statusService.markSent(notification);
        } catch (Exception exception) {
            LOGGER.warn("Notification event {} failed ({})",
                    notification.id(), exception.getClass().getSimpleName());
            try {
                statusService.markFailed(notification, exception);
            } catch (Exception statusException) {
                LOGGER.error("Notification event {} status update failed ({})",
                        notification.id(), statusException.getClass().getSimpleName());
            }
        }
    }
}
