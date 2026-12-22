package com.flyrank.platform.submission.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.flyrank.platform.notification.NotificationOutbox;
import com.flyrank.platform.notification.NotificationOutboxRepository;
import com.flyrank.platform.submission.Submission;
import com.flyrank.platform.submission.SubmissionRepository;
import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.tenant.TenantRepository;
import com.flyrank.platform.widget.Widget;
import com.flyrank.platform.widget.WidgetRepository;
import com.flyrank.platform.widget.WidgetStatus;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class SubmissionPersistenceService {

    private final SubmissionRepository submissionRepository;
    private final NotificationOutboxRepository notificationOutboxRepository;
    private final TenantRepository tenantRepository;
    private final WidgetRepository widgetRepository;
    private final ObjectMapper objectMapper;

    public SubmissionPersistenceService(
            SubmissionRepository submissionRepository,
            NotificationOutboxRepository notificationOutboxRepository,
            TenantRepository tenantRepository,
            WidgetRepository widgetRepository,
            ObjectMapper objectMapper) {
        this.submissionRepository = submissionRepository;
        this.notificationOutboxRepository = notificationOutboxRepository;
        this.tenantRepository = tenantRepository;
        this.widgetRepository = widgetRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public Submission persist(UUID tenantId, UUID widgetId, String idempotencyKey, JsonNode payload) {
        Widget widget = widgetRepository.findByTenant_IdAndIdAndStatus(tenantId, widgetId, WidgetStatus.ACTIVE)
                .orElseThrow(WidgetUnavailableException::new);
        Tenant tenant = tenantRepository.getReferenceById(tenantId);

        Submission submission = submissionRepository.saveAndFlush(
                new Submission(tenant, widget, idempotencyKey, payload));

        var eventPayload = objectMapper.createObjectNode();
        eventPayload.put("submissionId", submission.getId().toString());
        notificationOutboxRepository.saveAndFlush(
                new NotificationOutbox(tenant, submission, "LEAD_SUBMITTED", eventPayload));

        return submission;
    }
}
