package com.flyrank.platform.submission.service;

import java.util.UUID;

public interface SubmissionRateLimiter {

    boolean allow(UUID widgetPublicId, String clientIp);
}
