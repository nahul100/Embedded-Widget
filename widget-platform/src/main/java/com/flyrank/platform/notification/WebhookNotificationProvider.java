package com.flyrank.platform.notification;

import java.net.URI;

public interface WebhookNotificationProvider {

    void deliver(URI endpoint, String eventId, String jsonBody);
}
