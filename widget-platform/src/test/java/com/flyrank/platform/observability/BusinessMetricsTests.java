package com.flyrank.platform.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.flyrank.platform.ai.analysis.ClaimedLeadAnalysis;
import com.flyrank.platform.ai.analysis.LeadAnalysisLeaseService;
import com.flyrank.platform.ai.analysis.LeadAnalysisPreparationService;
import com.flyrank.platform.ai.analysis.LeadAnalysisProcessor;
import com.flyrank.platform.ai.analysis.LeadAnalysisStatusService;
import com.flyrank.platform.ai.analysis.AnalysisResultValidator;
import com.flyrank.platform.ai.provider.AIProvider;
import com.flyrank.platform.notification.ClaimedNotification;
import com.flyrank.platform.notification.NotificationDeliveryService;
import com.flyrank.platform.notification.NotificationOutboxClaimService;
import com.flyrank.platform.notification.NotificationOutboxStatusService;
import com.flyrank.platform.notification.NotificationOutboxWorker;
import com.flyrank.platform.submission.SubmissionRepository;
import com.flyrank.platform.submission.service.SubmissionNotFoundException;
import com.flyrank.platform.submission.service.SubmissionPayloadValidator;
import com.flyrank.platform.submission.service.SubmissionPersistenceService;
import com.flyrank.platform.submission.service.SubmissionRateLimiter;
import com.flyrank.platform.submission.service.SubmissionService;
import com.flyrank.platform.widget.WidgetRepository;
import com.flyrank.platform.widget.WidgetStatus;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

@Tag("unit")
class BusinessMetricsTests {

    @Test
    void rejectedSubmissionRecordsOnlyBoundedOutcomeTags() {
        MeterRegistry registry = new SimpleMeterRegistry();
        WidgetRepository widgets = mock(WidgetRepository.class);
        when(widgets.findByPublicIdAndStatus(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(WidgetStatus.ACTIVE)))
                .thenReturn(Optional.empty());
        var service = new SubmissionService(
                widgets,
                mock(SubmissionRepository.class),
                mock(SubmissionPayloadValidator.class),
                mock(SubmissionRateLimiter.class),
                mock(SubmissionPersistenceService.class),
                registry);
        UUID userSpecificId = UUID.randomUUID();

        assertThatThrownBy(() -> service.submit(
                userSpecificId, "person@example.test", null, "127.0.0.1"))
                .isInstanceOf(SubmissionNotFoundException.class);

        assertThat(registry.get("platform.submissions")
                .tag("outcome", "rejected").counter().count()).isEqualTo(1);
        assertThat(registry.get("platform.submissions.duration")
                .tag("outcome", "rejected").timer().count()).isEqualTo(1);
        assertNoPersonalMetricTags(registry, userSpecificId.toString(), "person@example.test");
    }

    @Test
    void notificationSuccessAndRetryAreMeasuredWithoutNotificationIdsInTags() {
        MeterRegistry registry = new SimpleMeterRegistry();
        NotificationOutboxClaimService claims = mock(NotificationOutboxClaimService.class);
        NotificationDeliveryService delivery = mock(NotificationDeliveryService.class);
        NotificationOutboxStatusService status = mock(NotificationOutboxStatusService.class);
        ClaimedNotification notification = notification();
        when(claims.claimBatch()).thenReturn(List.of(notification));
        when(claims.loadDetails(notification)).thenReturn(notification);
        var worker = new NotificationOutboxWorker(claims, delivery, status, registry, 3);

        worker.deliverAvailableEvents();
        assertThat(registry.get("platform.notifications.delivery")
                .tag("outcome", "success").counter().count()).isEqualTo(1);

        org.mockito.Mockito.reset(claims, delivery, status);
        when(claims.claimBatch()).thenReturn(List.of(notification));
        when(claims.loadDetails(notification)).thenReturn(notification);
        org.mockito.Mockito.doThrow(new IllegalStateException("provider error"))
                .when(delivery).deliver(notification);
        worker.deliverAvailableEvents();

        assertThat(registry.get("platform.notifications.delivery")
                .tag("outcome", "failure").counter().count()).isEqualTo(1);
        assertThat(registry.get("platform.notifications.retries").counter().count()).isEqualTo(1);
        assertThat(registry.get("platform.notifications.delivery.duration")
                .tag("outcome", "retry").timer().count()).isEqualTo(1);
        assertNoPersonalMetricTags(registry, notification.id().toString(), notification.tenantId().toString());
    }

    @Test
    void skippedAiAnalysisRecordsAggregateOutcomeAndDuration() {
        MeterRegistry registry = new SimpleMeterRegistry();
        LeadAnalysisPreparationService preparation = mock(LeadAnalysisPreparationService.class);
        ClaimedLeadAnalysis job = new ClaimedLeadAnalysis(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1);
        when(preparation.prepare(job)).thenReturn(null);
        var processor = new LeadAnalysisProcessor(
                preparation,
                mock(LeadAnalysisStatusService.class),
                mock(AIProvider.class),
                mock(AnalysisResultValidator.class),
                mock(LeadAnalysisLeaseService.class),
                registry,
                1000);

        processor.process(job);

        assertThat(registry.get("platform.ai.analysis")
                .tag("outcome", "skipped").counter().count()).isEqualTo(1);
        assertThat(registry.get("platform.ai.analysis.duration")
                .tag("outcome", "skipped").timer().count()).isEqualTo(1);
        assertNoPersonalMetricTags(registry, job.id().toString(), job.tenantId().toString());
    }

    private ClaimedNotification notification() {
        return new ClaimedNotification(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "LEAD_SUBMITTED",
                1,
                "test tenant",
                List.of(),
                null,
                null);
    }

    private void assertNoPersonalMetricTags(MeterRegistry registry, String... forbiddenValues) {
        assertThat(registry.getMeters()).isNotEmpty();
        for (var meter : registry.getMeters()) {
            assertThat(meter.getId().getTags())
                    .extracting(tag -> tag.getKey() + "=" + tag.getValue())
                    .allSatisfy(tag -> {
                        for (String forbiddenValue : forbiddenValues) {
                            assertThat(tag).doesNotContain(forbiddenValue);
                        }
                    });
            assertThat(meter.getId().getTags()).allSatisfy(tag ->
                    assertThat(tag.getKey()).isEqualTo("outcome"));
        }
    }
}
