package com.flyrank.platform.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.flyrank.platform.notification.NotificationOutbox;
import com.flyrank.platform.notification.NotificationOutboxRepository;
import com.flyrank.platform.submission.service.SubmissionPersistenceService;
import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.tenant.TenantRepository;
import com.flyrank.platform.widget.Widget;
import com.flyrank.platform.widget.WidgetRepository;
import com.flyrank.platform.widget.WidgetStatus;
import com.flyrank.platform.submission.service.SubmissionPayloadValidator;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.submissions.rate-limit.max-requests=3",
        "app.submissions.rate-limit.window-seconds=60"
})
@AutoConfigureMockMvc
class PublicSubmissionApiTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private WidgetRepository widgetRepository;

    @Autowired
    private SubmissionRepository submissionRepository;

    @Autowired
    private SubmissionPersistenceService submissionPersistenceService;

    @Autowired
    private NotificationOutboxRepository notificationOutboxRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean
    private NotificationOutboxRepository outboxRepositorySpy;

    @MockitoSpyBean
    private SubmissionPayloadValidator payloadValidatorSpy;

    private final List<UUID> tenantIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        tenantRepository.deleteAllById(tenantIds);
        tenantIds.clear();
    }

    @Test
    void acceptsValidSubmissionAndStoresOutboxEvent() throws Exception {
        Widget widget = createWidget();
        long outboxCount = notificationOutboxRepository.count();

        MvcResult result = submit(widget, "key-success", validPayload())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.submittedAt").isNotEmpty())
                .andReturn();

        UUID submissionId = UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString())
                .get("id").asString());
        Submission submission = submissionRepository.findById(submissionId).orElseThrow();
        assertThat(submission.getTenant().getId()).isEqualTo(widget.getTenant().getId());
        assertThat(submission.getWidget().getId()).isEqualTo(widget.getId());
        assertThat(notificationOutboxRepository.count()).isEqualTo(outboxCount + 1);
    }

    @Test
    void submissionIsNotVisibleThroughAnotherTenantScope() throws Exception {
        Widget submittedWidget = createWidget();
        Widget otherTenantWidget = createWidget();

        MvcResult result = submit(submittedWidget, "key-isolation", validPayload())
                .andExpect(status().isCreated())
                .andReturn();
        UUID submissionId = UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString())
                .get("id").asString());

        assertThat(submissionRepository.findByTenant_IdAndId(
                submittedWidget.getTenant().getId(), submissionId)).isPresent();
        assertThat(submissionRepository.findByTenant_IdAndId(
                otherTenantWidget.getTenant().getId(), submissionId)).isEmpty();
    }

    @Test
    void rejectsMissingRequiredField() throws Exception {
        Widget widget = createWidget();
        submit(widget, "key-missing", "{\"name\":\"Ada\"}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsInvalidEmail() throws Exception {
        Widget widget = createWidget();
        submit(widget, "key-email", "{\"name\":\"Ada\",\"email\":\"not-an-email\"}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsUnknownFields() throws Exception {
        Widget widget = createWidget();
        submit(widget, "key-unknown", "{\"name\":\"Ada\",\"email\":\"ada@example.test\",\"tenant_id\":\"forged\"}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void returnsNotFoundForInactiveOrMissingWidget() throws Exception {
        Widget widget = createWidget();
        widget.setStatus(WidgetStatus.INACTIVE);
        widgetRepository.saveAndFlush(widget);

        submit(widget, "key-inactive", validPayload()).andExpect(status().isNotFound());
        mockMvc.perform(post("/public/v1/widgets/{id}/submissions", UUID.randomUUID())
                        .header("Idempotency-Key", "key-missing-widget")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload()))
                .andExpect(status().isNotFound());
    }

    @Test
    void sameIdempotencyKeyAndPayloadReturnsExistingSubmission() throws Exception {
        Widget widget = createWidget();
        long submissionsBefore = submissionRepository.count();
        long outboxBefore = notificationOutboxRepository.count();

        MvcResult first = submit(widget, "key-replay", validPayload())
                .andExpect(status().isCreated())
                .andReturn();
        long submissionsAfterFirst = submissionRepository.count();
        long outboxAfterFirst = notificationOutboxRepository.count();
        MvcResult second = submit(widget, "key-replay", validPayload())
                .andExpect(status().isOk())
                .andReturn();

        assertThat(objectMapper.readTree(second.getResponse().getContentAsString()).get("id").asString())
                .isEqualTo(objectMapper.readTree(first.getResponse().getContentAsString()).get("id").asString());
        assertThat(submissionsAfterFirst).isEqualTo(submissionsBefore + 1);
        assertThat(outboxAfterFirst).isEqualTo(outboxBefore + 1);
        assertThat(submissionRepository.count()).isEqualTo(submissionsAfterFirst);
        assertThat(notificationOutboxRepository.count()).isEqualTo(outboxAfterFirst);
    }

    @Test
    void reusedIdempotencyKeyWithDifferentPayloadReturnsConflict() throws Exception {
        Widget widget = createWidget();
        long submissionsBefore = submissionRepository.count();
        long outboxBefore = notificationOutboxRepository.count();
        submit(widget, "key-conflict", validPayload()).andExpect(status().isCreated());
        long submissionsAfterFirst = submissionRepository.count();
        long outboxAfterFirst = notificationOutboxRepository.count();

        submit(widget, "key-conflict", "{\"name\":\"Grace\",\"email\":\"grace@example.test\"}")
                .andExpect(status().isConflict());
        assertThat(submissionsAfterFirst).isEqualTo(submissionsBefore + 1);
        assertThat(outboxAfterFirst).isEqualTo(outboxBefore + 1);
        assertThat(submissionRepository.count()).isEqualTo(submissionsAfterFirst);
        assertThat(notificationOutboxRepository.count()).isEqualTo(outboxAfterFirst);
    }

    @Test
    void concurrentIdenticalIdempotencyRequestsCreateOneSubmissionAndOutboxEvent() throws Exception {
        Widget widget = createWidget();
        long submissionsBefore = submissionRepository.count();
        long outboxBefore = notificationOutboxRepository.count();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> persistAfterBarrier(widget, "key-concurrent-replay", ready, start));
            var second = executor.submit(() -> persistAfterBarrier(widget, "key-concurrent-replay", ready, start));

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var firstResult = first.get(10, TimeUnit.SECONDS);
            var secondResult = second.get(10, TimeUnit.SECONDS);

            assertThat(firstResult.submission().getId()).isEqualTo(secondResult.submission().getId());
            assertThat(List.of(firstResult.replayed(), secondResult.replayed()))
                    .containsExactlyInAnyOrder(false, true);
        } finally {
            start.countDown();
            executor.shutdownNow();
        }

        assertThat(submissionRepository.count()).isEqualTo(submissionsBefore + 1);
        assertThat(notificationOutboxRepository.count()).isEqualTo(outboxBefore + 1);
    }

    @Test
    void submissionUsesLatestCommittedWidgetConfiguration() throws Exception {
        Widget widget = createWidget();
        ObjectNode updatedConfiguration = (ObjectNode) widget.getConfiguration().deepCopy();
        var fields = (tools.jackson.databind.node.ArrayNode) updatedConfiguration.get("fields");
        fields.add(objectMapper.createObjectNode()
                .put("name", "company")
                .put("label", "Company")
                .put("type", "text")
                .put("required", true));
        jdbcTemplate.update(
                "UPDATE widgets SET configuration = ?::jsonb, version = version + 1 WHERE id = ?",
                updatedConfiguration.toString(),
                widget.getId());

        submit(widget, "key-latest-config", validPayload())
                .andExpect(status().isBadRequest());
        assertThat(submissionRepository.findByTenant_IdAndWidget_IdAndIdempotencyKey(
                widget.getTenant().getId(), widget.getId(), "key-latest-config")).isEmpty();
    }

    @Test
    void widgetConfigurationUpdateWaitsForOngoingSubmission() throws Exception {
        Widget widget = createWidget();
        CountDownLatch validationStarted = new CountDownLatch(1);
        CountDownLatch continueValidation = new CountDownLatch(1);
        CountDownLatch updateStarted = new CountDownLatch(1);
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            validationStarted.countDown();
            if (!continueValidation.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting to continue payload validation");
            }
            return invocation.callRealMethod();
        }).when(payloadValidatorSpy).validate(any(Widget.class), any());

        ObjectNode changedConfiguration = (ObjectNode) widget.getConfiguration().deepCopy();
        changedConfiguration.put("title", "Updated title");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var submission = executor.submit(() -> submissionPersistenceService.persist(
                    widget.getTenant().getId(),
                    widget.getId(),
                    "key-config-lock",
                    objectMapper.readTree(validPayload())));
            assertThat(validationStarted.await(5, TimeUnit.SECONDS)).isTrue();

            var update = executor.submit(() -> {
                updateStarted.countDown();
                return jdbcTemplate.update(
                        "UPDATE widgets SET configuration = ?::jsonb, version = version + 1 WHERE id = ?",
                        changedConfiguration.toString(),
                        widget.getId());
            });
            assertThat(updateStarted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> update.get(200, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);

            continueValidation.countDown();
            assertThat(submission.get(5, TimeUnit.SECONDS).replayed()).isFalse();
            assertThat(update.get(5, TimeUnit.SECONDS)).isEqualTo(1);
        } finally {
            continueValidation.countDown();
            executor.shutdownNow();
        }

        Widget updatedWidget = widgetRepository.findById(widget.getId()).orElseThrow();
        assertThat(updatedWidget.getConfiguration().get("title").asString()).isEqualTo("Updated title");
        assertThat(submissionRepository.findByTenant_IdAndWidget_IdAndIdempotencyKey(
                widget.getTenant().getId(), widget.getId(), "key-config-lock")).isPresent();
    }

    @Test
    void rateLimitsRequestsPerWidgetAndClientIp() throws Exception {
        Widget widget = createWidget();
        submit(widget, "key-rate-1", validPayload()).andExpect(status().isCreated());
        submit(widget, "key-rate-2", validPayload()).andExpect(status().isCreated());
        submit(widget, "key-rate-3", validPayload()).andExpect(status().isCreated());
        submit(widget, "key-rate-4", validPayload()).andExpect(status().isTooManyRequests());
    }

    @Test
    void outboxFailureRollsBackSubmission() throws Exception {
        Widget widget = createWidget();
        long submissionsBefore = submissionRepository.count();
        doThrow(new DataIntegrityViolationException("simulated outbox failure"))
                .when(outboxRepositorySpy).saveAndFlush(any(NotificationOutbox.class));

        submit(widget, "key-rollback", validPayload())
                .andExpect(status().isInternalServerError());

        assertThat(submissionRepository.count()).isEqualTo(submissionsBefore);
    }

    @Test
    void enforcesBodySizeLimit() throws Exception {
        Widget widget = createWidget();
        String oversizedPayload = "{\"name\":\"" + "x".repeat(17_000)
                + "\",\"email\":\"ada@example.test\"}";

        submit(widget, "key-large", oversizedPayload)
                .andExpect(status().isPayloadTooLarge());
    }

    private org.springframework.test.web.servlet.ResultActions submit(
            Widget widget,
            String idempotencyKey,
            String body) throws Exception {
        return mockMvc.perform(post("/public/v1/widgets/{id}/submissions", widget.getPublicId())
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private com.flyrank.platform.submission.service.SubmissionResult persistAfterBarrier(
            Widget widget,
            String idempotencyKey,
            CountDownLatch ready,
            CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new AssertionError("Timed out waiting to start concurrent idempotency requests");
        }
        return submissionPersistenceService.persist(
                widget.getTenant().getId(),
                widget.getId(),
                idempotencyKey,
                objectMapper.readTree(validPayload()));
    }

    private Widget createWidget() throws Exception {
        String unique = UUID.randomUUID().toString();
        Tenant tenant = tenantRepository.saveAndFlush(new Tenant("Test tenant " + unique, "test-" + unique));
        tenantIds.add(tenant.getId());
        ObjectNode configuration = (ObjectNode) objectMapper.readTree("""
                {
                  "title":"Contact Us",
                  "description":"Send us a message",
                  "submitButtonLabel":"Send Message",
                  "theme":{
                    "primaryColor":"#2563eb",
                    "backgroundColor":"#ffffff",
                    "textColor":"#111827"
                  },
                  "fields":[
                    {"name":"name","label":"Full Name","type":"text","required":true},
                    {"name":"email","label":"Email","type":"email","required":true}
                  ]
                }
                """);
        UUID widgetId = jdbcTemplate.queryForObject(
                "INSERT INTO widgets (tenant_id, name, slug, configuration) VALUES (?, ?, ?, ?::jsonb) RETURNING id",
                UUID.class,
                tenant.getId(),
                "Contact form",
                "contact-" + unique,
                configuration.toString());
        return widgetRepository.findById(widgetId).orElseThrow();
    }

    private String validPayload() {
        return "{\"name\":\"Ada Lovelace\",\"email\":\"ada@example.test\"}";
    }
}
