package com.flyrank.platform.notification;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("!performance")
public class JavaHttpWebhookNotificationProvider implements WebhookNotificationProvider {

    private final HttpClient httpClient;
    private final Duration readTimeout;
    private final Set<String> allowedHosts;

    public JavaHttpWebhookNotificationProvider(
            @Value("${app.notifications.webhook.connect-timeout-ms:2000}") long connectTimeoutMs,
            @Value("${app.notifications.webhook.read-timeout-ms:5000}") long readTimeoutMs,
            @Value("${app.notifications.webhook.allowed-hosts:}") String allowedHosts) {
        if (connectTimeoutMs < 1 || readTimeoutMs < 1) {
            throw new IllegalArgumentException("Webhook timeouts must be positive");
        }
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.readTimeout = Duration.ofMillis(readTimeoutMs);
        this.allowedHosts = Arrays.stream(allowedHosts.split(","))
                .map(String::strip)
                .filter(host -> !host.isEmpty())
                .map(host -> host.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public void deliver(URI endpoint, String eventId, String jsonBody) {
        validateEndpoint(endpoint);
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(readTimeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("Idempotency-Key", eventId)
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();
        try {
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Webhook returned HTTP " + response.statusCode());
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Webhook request was interrupted");
        } catch (IOException exception) {
            throw new IllegalStateException("Webhook request failed");
        }
    }

    private void validateEndpoint(URI endpoint) {
        if (endpoint == null || !"https".equalsIgnoreCase(endpoint.getScheme())
                || endpoint.getHost() == null || endpoint.getUserInfo() != null
                || endpoint.getFragment() != null) {
            throw new IllegalArgumentException("Webhook endpoint must be an HTTPS URL without user info");
        }

        String host = endpoint.getHost().toLowerCase(Locale.ROOT);
        if (allowedHosts.isEmpty() || !allowedHosts.contains(host)) {
            throw new IllegalArgumentException("Webhook host is not allowlisted");
        }
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                        || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                        || address.isMulticastAddress()) {
                    throw new IllegalArgumentException("Webhook host resolves to a non-public address");
                }
            }
        } catch (IOException exception) {
            throw new IllegalArgumentException("Webhook host could not be resolved");
        }
    }
}
