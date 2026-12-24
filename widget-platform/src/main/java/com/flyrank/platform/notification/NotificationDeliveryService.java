package com.flyrank.platform.notification;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import tools.jackson.databind.ObjectMapper;

@Service
public class NotificationDeliveryService {

    private final EmailNotificationProvider emailProvider;
    private final WebhookNotificationProvider webhookProvider;
    private final ObjectMapper objectMapper;
    private final boolean emailEnabled;

    public NotificationDeliveryService(
            EmailNotificationProvider emailProvider,
            WebhookNotificationProvider webhookProvider,
            ObjectMapper objectMapper,
            @Value("${app.notifications.email.enabled:true}") boolean emailEnabled) {
        this.emailProvider = emailProvider;
        this.webhookProvider = webhookProvider;
        this.objectMapper = objectMapper;
        this.emailEnabled = emailEnabled;
    }

    public void deliver(ClaimedNotification notification) {
        if (!"LEAD_SUBMITTED".equals(notification.eventType())) {
            throw new IllegalArgumentException("Unsupported notification event type");
        }

        List<Exception> failures = new ArrayList<>();
        boolean attempted = false;
        if (emailEnabled && !notification.ownerEmails().isEmpty()) {
            attempted = true;
            try {
                emailProvider.send(
                        notification.ownerEmails(),
                        "New lead submitted to " + notification.tenantName(),
                        emailBody(notification));
            } catch (Exception exception) {
                failures.add(exception);
            }
        }
        if (notification.webhookUrl() != null && !notification.webhookUrl().isBlank()) {
            attempted = true;
            try {
                webhookProvider.deliver(
                        URI.create(notification.webhookUrl()),
                        notification.id().toString(),
                        webhookBody(notification));
            } catch (Exception exception) {
                failures.add(exception);
            }
        }

        if (!attempted) {
            throw new IllegalStateException("No notification destination is configured");
        }
        if (!failures.isEmpty()) {
            throw new NotificationDeliveryException(failures);
        }
    }

    private String emailBody(ClaimedNotification notification) {
        StringBuilder body = new StringBuilder("A new lead was submitted.\n\n");
        notification.submissionPayload().properties().forEach(property ->
                body.append(property.getKey()).append(": ")
                        .append(property.getValue().asStringOpt().orElse("[invalid value]"))
                        .append('\n'));
        return body.toString();
    }

    private String webhookBody(ClaimedNotification notification) {
        var body = objectMapper.createObjectNode();
        body.put("id", notification.id().toString());
        body.put("type", notification.eventType());
        body.put("submissionId", notification.submissionId().toString());
        body.set("data", notification.submissionPayload().deepCopy());
        try {
            return objectMapper.writeValueAsString(body);
        } catch (Exception exception) {
            throw new IllegalStateException("Notification event could not be serialized");
        }
    }
}
