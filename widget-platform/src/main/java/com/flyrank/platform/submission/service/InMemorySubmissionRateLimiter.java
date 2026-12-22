package com.flyrank.platform.submission.service;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class InMemorySubmissionRateLimiter implements SubmissionRateLimiter {

    private final ConcurrentMap<RateLimitKey, Bucket> buckets = new ConcurrentHashMap<>();
    private final int maxRequests;
    private final long windowNanos;

    public InMemorySubmissionRateLimiter(
            @Value("${app.submissions.rate-limit.max-requests:20}") int maxRequests,
            @Value("${app.submissions.rate-limit.window-seconds:60}") long windowSeconds) {
        if (maxRequests < 1 || windowSeconds < 1) {
            throw new IllegalArgumentException("Submission rate limit settings must be positive");
        }
        this.maxRequests = maxRequests;
        this.windowNanos = Duration.ofSeconds(windowSeconds).toNanos();
    }

    @Override
    public boolean allow(UUID widgetPublicId, String clientIp) {
        RateLimitKey key = new RateLimitKey(widgetPublicId, clientIp == null ? "unknown" : clientIp);
        long now = System.nanoTime();
        Bucket bucket = buckets.computeIfAbsent(key, ignored -> new Bucket(now));
        boolean allowed = bucket.tryAcquire(now, windowNanos, maxRequests);

        if (buckets.size() > 10_000) {
            buckets.entrySet().removeIf(entry -> now - entry.getValue().lastAccess > windowNanos * 2);
        }
        return allowed;
    }

    private record RateLimitKey(UUID widgetPublicId, String clientIp) {
    }

    private static final class Bucket {
        private long windowStarted;
        private long lastAccess;
        private final AtomicInteger requestCount = new AtomicInteger();

        private Bucket(long now) {
            this.windowStarted = now;
            this.lastAccess = now;
        }

        private synchronized boolean tryAcquire(long now, long windowNanos, int maxRequests) {
            lastAccess = now;
            if (now - windowStarted >= windowNanos) {
                windowStarted = now;
                requestCount.set(0);
            }
            return requestCount.incrementAndGet() <= maxRequests;
        }
    }
}
