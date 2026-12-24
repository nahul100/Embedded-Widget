package com.flyrank.platform.notification;

import java.util.List;

public class NotificationDeliveryException extends RuntimeException {

    public NotificationDeliveryException(List<Exception> failures) {
        super("One or more notification channels failed", failures.getFirst());
        for (int index = 1; index < failures.size(); index++) {
            addSuppressed(failures.get(index));
        }
    }
}
