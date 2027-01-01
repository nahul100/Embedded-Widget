package com.flyrank.platform.submission.service;

import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import com.flyrank.platform.submission.Submission;
import com.flyrank.platform.submission.SubmissionRepository;
import com.flyrank.platform.widget.Widget;
import com.flyrank.platform.widget.WidgetRepository;
import com.flyrank.platform.widget.WidgetStatus;

import tools.jackson.databind.JsonNode;

@Service
public class SubmissionService {

    private static final String IDEMPOTENCY_CONSTRAINT = "submissions_tenant_widget_idempotency_uq";
    private static final int IDEMPOTENCY_KEY_MAX_LENGTH = 255;

    private final WidgetRepository widgetRepository;
    private final SubmissionRepository submissionRepository;
    private final SubmissionPayloadValidator payloadValidator;
    private final SubmissionRateLimiter rateLimiter;
    private final SubmissionPersistenceService persistenceService;
    private final MeterRegistry meterRegistry;
    private final Counter acceptedSubmissions;
    private final Counter replayedSubmissions;
    private final Counter rejectedSubmissions;
    private final Counter failedSubmissions;

    public SubmissionService(
            WidgetRepository widgetRepository,
            SubmissionRepository submissionRepository,
            SubmissionPayloadValidator payloadValidator,
            SubmissionRateLimiter rateLimiter,
            SubmissionPersistenceService persistenceService,
            MeterRegistry meterRegistry) {
        this.widgetRepository = widgetRepository;
        this.submissionRepository = submissionRepository;
        this.payloadValidator = payloadValidator;
        this.rateLimiter = rateLimiter;
        this.persistenceService = persistenceService;
        this.meterRegistry = meterRegistry;
        this.acceptedSubmissions = submissionCounter(meterRegistry, "accepted");
        this.replayedSubmissions = submissionCounter(meterRegistry, "replayed");
        this.rejectedSubmissions = submissionCounter(meterRegistry, "rejected");
        this.failedSubmissions = submissionCounter(meterRegistry, "error");
    }

    public SubmissionResult submit(
            UUID publicId,
            String idempotencyKey,
            JsonNode payload,
            String clientIp) {
        Timer.Sample timer = Timer.start(meterRegistry);
            String outcome = "error";
        try {
            SubmissionResult result = submitValidated(publicId, idempotencyKey, payload, clientIp);
            if (result.replayed()) {
                replayedSubmissions.increment();
                outcome = "replayed";
            } else {
                acceptedSubmissions.increment();
                outcome = "accepted";
            }
            return result;
        } catch (RuntimeException exception) {
            if (isRejectedSubmission(exception)) {
                rejectedSubmissions.increment();
                outcome = "rejected";
            } else {
                failedSubmissions.increment();
            }
            throw exception;
        } finally {
            timer.stop(Timer.builder("platform.submissions.duration")
                    .tag("outcome", outcome)
                    .register(meterRegistry));
        }
    }

    private boolean isRejectedSubmission(RuntimeException exception) {
        return exception instanceof SubmissionNotFoundException
                || exception instanceof SubmissionConflictException
                || exception instanceof SubmissionRateLimitExceededException
                || exception instanceof SubmissionValidationException
                || exception instanceof SpamSubmissionException;
    }

    private SubmissionResult submitValidated(
            UUID publicId,
            String idempotencyKey,
            JsonNode payload,
            String clientIp) {
        String normalizedKey = normalizeIdempotencyKey(idempotencyKey);
        Widget widget = widgetRepository.findByPublicIdAndStatus(publicId, WidgetStatus.ACTIVE)
                .orElseThrow(SubmissionNotFoundException::new);

        if (!rateLimiter.allow(widget.getPublicId(), clientIp)) {
            throw new SubmissionRateLimitExceededException();
        }

        if (payload == null || !payload.isObject()) {
            throw new SubmissionValidationException("Submission data must be a JSON object");
        }
        JsonNode honeypot = payload.get("_honeypot");
        if (honeypot != null && !honeypot.isNull()
                && (honeypot.asStringOpt().isEmpty() || !honeypot.asString().isBlank())) {
            throw new SpamSubmissionException();
        }

        JsonNode normalizedPayload = payloadValidator.validate(widget, payload);
        UUID tenantId = widget.getTenant().getId();
        UUID widgetId = widget.getId();

        try {
            return persistenceService.persist(tenantId, widgetId, normalizedKey, payload);
        } catch (DataIntegrityViolationException exception) {
            if (!isIdempotencyConstraintViolation(exception)) {
                throw exception;
            }
            Submission concurrentSubmission = submissionRepository
                    .findByTenant_IdAndWidget_IdAndIdempotencyKey(tenantId, widgetId, normalizedKey)
                    .orElseThrow(() -> exception);
            return existingResult(concurrentSubmission, normalizedPayload);
        } catch (WidgetUnavailableException exception) {
            throw new SubmissionNotFoundException();
        }
    }

    private Counter submissionCounter(MeterRegistry registry, String outcome) {
        return Counter.builder("platform.submissions")
                .description("Lead submissions by aggregate outcome")
                .tag("outcome", outcome)
                .register(registry);
    }

    private SubmissionResult existingResult(Submission existing, JsonNode normalizedPayload) {
        if (!existing.getPayload().equals(normalizedPayload)) {
            throw new SubmissionConflictException();
        }
        return new SubmissionResult(existing, true);
    }

    private String normalizeIdempotencyKey(String key) {
        if (key == null || key.isBlank()) {
            throw new SubmissionValidationException("Idempotency-Key header is required");
        }
        String normalized = key.strip();
        if (normalized.length() > IDEMPOTENCY_KEY_MAX_LENGTH) {
            throw new SubmissionValidationException("Idempotency-Key is too long");
        }
        for (int i = 0; i < normalized.length(); i++) {
            if (Character.isISOControl(normalized.charAt(i))) {
                throw new SubmissionValidationException("Idempotency-Key is invalid");
            }
        }
        return normalized;
    }

    private boolean isIdempotencyConstraintViolation(DataIntegrityViolationException exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation) {
                return "23505".equals(violation.getSQLException().getSQLState())
                        && IDEMPOTENCY_CONSTRAINT.equals(violation.getConstraintName());
            }
            cause = cause.getCause();
        }
        return false;
    }
}
