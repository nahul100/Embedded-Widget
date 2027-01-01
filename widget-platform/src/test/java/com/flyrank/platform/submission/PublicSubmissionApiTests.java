package com.flyrank.platform.submission;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.flyrank.platform.notification.EmailNotificationProvider;
import com.flyrank.platform.notification.NotificationOutbox;
import com.flyrank.platform.notification.NotificationOutboxClaimService;
import com.flyrank.platform.notification.NotificationOutboxRepository;
import com.flyrank.platform.notification.NotificationOutboxStatusService;
import com.flyrank.platform.notification.NotificationOutboxWorker;
import com.flyrank.platform.notification.WebhookNotificationProvider;
import com.flyrank.platform.submission.service.SubmissionPayloadValidator;
import com.flyrank.platform.submission.service.SubmissionPersistenceService;
import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.tenant.TenantRepository;
import com.flyrank.platform.widget.Widget;
import com.flyrank.platform.widget.WidgetRepository;
import com.flyrank.platform.widget.WidgetStatus;
import com.flyrank.platform.support.TestPostgresDatabaseInitializer;
import com.flyrank.platform.ai.provider.AIProvider;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest(properties = {
        "app.submissions.rate-limit.max-requests=3",
        "app.submissions.rate-limit.window-seconds=60",
        "app.notifications.poll-interval-ms=3600000",
        "app.notifications.max-attempts=3",
        "app.notifications.retry-base-seconds=2",
        "app.notifications.retry-max-seconds=5"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestPostgresDatabaseInitializer.class)
@Tag("integration")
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
    private NotificationOutboxWorker notificationOutboxWorker;

    @Autowired
    private NotificationOutboxClaimService notificationOutboxClaimService;

    @Autowired
    private NotificationOutboxStatusService notificationOutboxStatusService;

    @Autowired
    private NotificationOutboxRepository notificationOutboxRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoSpyBean
    private NotificationOutboxRepository outboxRepositorySpy;

    @MockitoSpyBean
    private SubmissionPayloadValidator payloadValidatorSpy;

    @MockitoBean
    private EmailNotificationProvider emailProvider;

    @MockitoBean
    private AIProvider aiProvider;

    @MockitoBean
    private WebhookNotificationProvider webhookProvider;

    private final List<UUID> tenantIds = new ArrayList<>();
    private final List<UUID> userIds = new ArrayList<>();

    @BeforeEach
    void resetNotificationProviders() {
        reset(emailProvider, webhookProvider);
    }

    @AfterEach
    void cleanUp() {
        tenantRepository.deleteAllById(tenantIds);
        tenantIds.clear();
        userIds.forEach(userId -> jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId));
        userIds.clear();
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
    void workerDeliversLeadToOwnerEmailAndTenantWebhook() throws Exception {
        Widget widget = createWidget();
        String ownerEmail = createOwner(widget.getTenant());
        String webhookUrl = "https://hooks.example.test/lead";
        jdbcTemplate.update(
                "UPDATE tenants SET notification_webhook_url = ? WHERE id = ?",
                webhookUrl,
                widget.getTenant().getId());
        MvcResult result = submit(widget, "key-delivery-success", validPayload())
                .andExpect(status().isCreated())
                .andReturn();
        UUID submissionId = responseSubmissionId(result);

        notificationOutboxWorker.deliverAvailableEvents();

        verify(emailProvider, atLeastOnce()).send(
                org.mockito.ArgumentMatchers.argThat(recipients -> recipients.contains(ownerEmail)),
                anyString(),
                contains("Ada Lovelace"));
        verify(webhookProvider, atLeastOnce()).deliver(
                eq(URI.create(webhookUrl)),
                anyString(),
                contains("ada@example.test"));
        var event = jdbcTemplate.queryForMap(
                "SELECT status, attempts, sent_at FROM notification_outbox WHERE submission_id = ?",
                submissionId);
        assertThat(event.get("status")).isEqualTo("sent");
        assertThat(event.get("attempts")).isEqualTo(1);
        assertThat(event.get("sent_at")).isNotNull();
    }

    @Test
    void failedDeliveryUsesBoundedExponentialBackoffAndStopsAtRetryLimit() throws Exception {
        Widget widget = createWidget();
        createOwner(widget.getTenant());
        MvcResult result = submit(widget, "key-delivery-retry", validPayload())
                .andExpect(status().isCreated())
                .andReturn();
        UUID submissionId = responseSubmissionId(result);
        UUID outboxId = outboxIdFor(submissionId);
        doThrow(new IllegalStateException("must not persist sensitive provider details"))
                .when(emailProvider).send(anyList(), anyString(), anyString());

        notificationOutboxWorker.deliverAvailableEvents();

        var failedAttempt = jdbcTemplate.queryForMap(
                "SELECT status, attempts, last_error FROM notification_outbox WHERE id = ?", outboxId);
        assertThat(failedAttempt.get("status")).isEqualTo("pending");
        assertThat(failedAttempt.get("attempts")).isEqualTo(1);
        assertRetryDelay(outboxId, 2);
        assertThat(failedAttempt.get("last_error")).isEqualTo("NotificationDeliveryException");
        assertThat(failedAttempt.get("last_error").toString())
                .doesNotContain("sensitive provider details");

        makeOutboxAvailable(outboxId);
        notificationOutboxWorker.deliverAvailableEvents();

        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM notification_outbox WHERE id = ?", String.class, outboxId))
                .isEqualTo("pending");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT attempts FROM notification_outbox WHERE id = ?", Integer.class, outboxId))
                .isEqualTo(2);
        assertRetryDelay(outboxId, 4);

        makeOutboxAvailable(outboxId);
        notificationOutboxWorker.deliverAvailableEvents();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM notification_outbox WHERE id = ?", String.class, outboxId))
                .isEqualTo("failed");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT attempts FROM notification_outbox WHERE id = ?", Integer.class, outboxId))
                .isEqualTo(3);
        assertRetryDelay(outboxId, 5);

        notificationOutboxWorker.deliverAvailableEvents();
        verify(emailProvider, times(3)).send(anyList(), anyString(), anyString());
    }

    @Test
    void expiredProcessingNotificationIsRecoveredAfterWorkerCrash() throws Exception {
        Widget widget = createWidget();
        createOwner(widget.getTenant());
        UUID submissionId = responseSubmissionId(
                submit(widget, "key-worker-crash", validPayload()).andExpect(status().isCreated()).andReturn());
        UUID outboxId = outboxIdFor(submissionId);

        assertThat(notificationOutboxClaimService.claimBatch())
                .extracting(event -> event.id())
                .containsExactly(outboxId);
        jdbcTemplate.update("""
                UPDATE notification_outbox
                SET updated_at = CURRENT_TIMESTAMP - INTERVAL '1 hour'
                WHERE id = ?
                """, outboxId);

        notificationOutboxWorker.deliverAvailableEvents();

        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM notification_outbox WHERE id = ?", String.class, outboxId))
                .isEqualTo("sent");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT attempts FROM notification_outbox WHERE id = ?", Integer.class, outboxId))
                .isEqualTo(2);
    }

    @Test
    void staleNotificationAttemptCannotOverwriteTheCurrentLease() throws Exception {
        Widget widget = createWidget();
        UUID submissionId = responseSubmissionId(
                submit(widget, "key-stale-worker", validPayload()).andExpect(status().isCreated()).andReturn());
        UUID outboxId = outboxIdFor(submissionId);
        var staleClaim = notificationOutboxClaimService.claimBatch().getFirst();
        jdbcTemplate.update("""
                UPDATE notification_outbox
                SET updated_at = CURRENT_TIMESTAMP - INTERVAL '1 hour'
                WHERE id = ?
                """, outboxId);

        var currentClaim = notificationOutboxClaimService.claimBatch().getFirst();

        assertThat(currentClaim.attempts()).isEqualTo(staleClaim.attempts() + 1);
        assertThatThrownBy(() -> notificationOutboxStatusService.markSent(staleClaim))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("claim was lost");
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> staleFailure = executor.submit(() -> {
                ready.countDown();
                awaitStatusRace(start);
                try {
                    notificationOutboxStatusService.markFailed(
                            staleClaim, new IllegalStateException("stale worker"));
                    return false;
                } catch (IllegalStateException exception) {
                    if (!exception.getMessage().contains("claim was lost")) {
                        throw exception;
                    }
                    return true;
                }
            });
            Future<?> currentSuccess = executor.submit(() -> {
                ready.countDown();
                awaitStatusRace(start);
                notificationOutboxStatusService.markSent(currentClaim);
                return null;
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            currentSuccess.get(5, TimeUnit.SECONDS);
            assertThat(staleFailure.get(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            start.countDown();
            executor.shutdownNow();
        }

        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM notification_outbox WHERE id = ?", String.class, outboxId))
                .isEqualTo("sent");
    }

    private void awaitStatusRace(CountDownLatch start) throws InterruptedException {
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new AssertionError("Timed out waiting to race notification status updates");
        }
    }

    @Test
    void oneFailedEventDoesNotStopDeliveryOfTheNextEvent() throws Exception {
        Widget widget = createWidget();
        createOwner(widget.getTenant());
        submit(widget, "key-isolated-failure-a", validPayload()).andExpect(status().isCreated());
        submit(widget, "key-isolated-failure-b", validPayload()).andExpect(status().isCreated());
        AtomicInteger sends = new AtomicInteger();
        doAnswer(invocation -> {
            if (sends.getAndIncrement() == 0) {
                throw new IllegalStateException("simulated provider outage");
            }
            return null;
        }).when(emailProvider).send(anyList(), anyString(), anyString());

        notificationOutboxWorker.deliverAvailableEvents();

        var counts = jdbcTemplate.queryForMap("""
                SELECT count(*) FILTER (WHERE status = 'sent') AS sent_count,
                       count(*) FILTER (WHERE status = 'pending') AS pending_count
                FROM notification_outbox
                WHERE tenant_id = ?
                """, widget.getTenant().getId());
        assertThat(counts.get("sent_count")).isEqualTo(1L);
        assertThat(counts.get("pending_count")).isEqualTo(1L);
        assertThat(sends.get()).isEqualTo(2);
    }

    @Test
    void concurrentWorkersClaimEachOutboxEventOnlyOnce() throws Exception {
        Widget widget = createWidget();
        UUID firstSubmission = responseSubmissionId(
                submit(widget, "key-worker-a", validPayload()).andExpect(status().isCreated()).andReturn());
        UUID secondSubmission = responseSubmissionId(
                submit(widget, "key-worker-b", validPayload()).andExpect(status().isCreated()).andReturn());
        UUID firstOutboxId = outboxIdFor(firstSubmission);
        UUID secondOutboxId = outboxIdFor(secondSubmission);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> claimAfterBarrier(ready, start));
            var second = executor.submit(() -> claimAfterBarrier(ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var firstBatch = first.get(10, TimeUnit.SECONDS);
            var secondBatch = second.get(10, TimeUnit.SECONDS);
            List<UUID> claimedIds = new ArrayList<>();
            firstBatch.forEach(event -> claimedIds.add(event.id()));
            secondBatch.forEach(event -> claimedIds.add(event.id()));
            assertThat(claimedIds).containsExactlyInAnyOrder(firstOutboxId, secondOutboxId);
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentOutboxClaimSkipsAnEligibleRowLockedByAnotherTransaction() throws Exception {
        Widget widget = createWidget();
        UUID firstSubmission = responseSubmissionId(
                submit(widget, "key-locked-outbox-a", validPayload()).andExpect(status().isCreated()).andReturn());
        UUID secondSubmission = responseSubmissionId(
                submit(widget, "key-locked-outbox-b", validPayload()).andExpect(status().isCreated()).andReturn());
        UUID lockedOutboxId = outboxIdFor(firstSubmission);
        UUID expectedOutboxId = outboxIdFor(secondSubmission);
        jdbcTemplate.update("""
                UPDATE notification_outbox
                SET available_at = CURRENT_TIMESTAMP - INTERVAL '2 minutes'
                WHERE id = ?
                """, lockedOutboxId);
        jdbcTemplate.update("""
                UPDATE notification_outbox
                SET available_at = CURRENT_TIMESTAMP - INTERVAL '1 minute'
                WHERE id = ?
                """, expectedOutboxId);

        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<?> lockHolder = executor.submit(
                () -> holdOutboxRowLock(lockedOutboxId, lockAcquired, releaseLock));
        Future<List<com.flyrank.platform.notification.ClaimedNotification>> claim = null;
        try {
            assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();
            claim = executor.submit(notificationOutboxClaimService::claimBatch);
            List<com.flyrank.platform.notification.ClaimedNotification> claimed =
                    claim.get(2, TimeUnit.SECONDS);
            assertThat(claimed).extracting(event -> event.id()).containsExactly(expectedOutboxId);
        } finally {
            releaseLock.countDown();
            lockHolder.get(5, TimeUnit.SECONDS);
            if (claim != null && !claim.isDone()) {
                claim.get(5, TimeUnit.SECONDS);
            }
            executor.shutdownNow();
        }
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
    void concurrentHttpReplaysPersistExactlyOneSubmissionAndOutboxEvent() throws Exception {
        Widget widget = createWidget();
        String idempotencyKey = "key-concurrent-http-replay";
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() ->
                    submitHttpAfterBarrier(widget, idempotencyKey, ready, start));
            var second = executor.submit(() ->
                    submitHttpAfterBarrier(widget, idempotencyKey, ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            MvcResult firstResponse = first.get(10, TimeUnit.SECONDS);
            MvcResult secondResponse = second.get(10, TimeUnit.SECONDS);
            assertThat(List.of(firstResponse.getResponse().getStatus(), secondResponse.getResponse().getStatus()))
                    .containsExactlyInAnyOrder(201, 200);
            String firstId = objectMapper.readTree(firstResponse.getResponse().getContentAsString())
                    .get("id").asString();
            String secondId = objectMapper.readTree(secondResponse.getResponse().getContentAsString())
                    .get("id").asString();
            assertThat(firstId).isEqualTo(secondId);

            UUID submissionId = UUID.fromString(firstId);
            assertThat(jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM submissions
                    WHERE tenant_id = ? AND widget_id = ? AND idempotency_key = ?
                    """, Integer.class, widget.getTenant().getId(), widget.getId(), idempotencyKey)).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM notification_outbox
                    WHERE tenant_id = ? AND submission_id = ?
                    """, Integer.class, widget.getTenant().getId(), submissionId)).isEqualTo(1);
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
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
        long submissionsBefore = countTenantSubmissions(widget.getTenant().getId());
        long outboxBefore = countTenantOutbox(widget.getTenant().getId());
        doThrow(new DataIntegrityViolationException("simulated outbox failure"))
                .when(outboxRepositorySpy).saveAndFlush(any(NotificationOutbox.class));

        submit(widget, "key-rollback", validPayload())
                .andExpect(status().isInternalServerError());

        verify(outboxRepositorySpy).saveAndFlush(any(NotificationOutbox.class));
        assertThat(countTenantSubmissions(widget.getTenant().getId())).isEqualTo(submissionsBefore);
        assertThat(countTenantOutbox(widget.getTenant().getId())).isEqualTo(outboxBefore);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM submissions
                WHERE tenant_id = ? AND widget_id = ? AND idempotency_key = 'key-rollback'
                """, Integer.class, widget.getTenant().getId(), widget.getId())).isZero();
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

    private UUID responseSubmissionId(MvcResult result) throws Exception {
        return UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString())
                .get("id").asString());
    }

    private String createOwner(Tenant tenant) {
        String ownerEmail = "owner-" + UUID.randomUUID() + "@example.test";
        UUID userId = jdbcTemplate.queryForObject(
                """
                INSERT INTO users (email, password_hash, display_name)
                VALUES (?, 'test-hash', 'Test owner')
                RETURNING id
                """,
                UUID.class,
                ownerEmail);
        userIds.add(userId);
        jdbcTemplate.update(
                "INSERT INTO tenant_memberships (tenant_id, user_id, role) VALUES (?, ?, 'owner')",
                tenant.getId(),
                userId);
        return ownerEmail;
    }

    private List<com.flyrank.platform.notification.ClaimedNotification> claimAfterBarrier(
            CountDownLatch ready,
            CountDownLatch start) {
        ready.countDown();
        try {
            if (!start.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting to start concurrent notification workers");
            }
            return notificationOutboxClaimService.claimBatch();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Concurrent worker test was interrupted");
        }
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

    private MvcResult submitHttpAfterBarrier(
            Widget widget,
            String idempotencyKey,
            CountDownLatch ready,
            CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new AssertionError("Timed out waiting to start concurrent HTTP submissions");
        }
        return submit(widget, idempotencyKey, validPayload()).andReturn();
    }

    private void holdOutboxRowLock(
            UUID outboxId,
            CountDownLatch lockAcquired,
            CountDownLatch releaseLock) {
        new TransactionTemplate(transactionManager).executeWithoutResult(transactionStatus -> {
            UUID locked = jdbcTemplate.queryForObject(
                    "SELECT id FROM notification_outbox WHERE id = ? FOR UPDATE",
                    UUID.class,
                    outboxId);
            assertThat(locked).isEqualTo(outboxId);
            lockAcquired.countDown();
            awaitLockRelease(releaseLock);
        });
    }

    private void awaitLockRelease(CountDownLatch releaseLock) {
        try {
            if (!releaseLock.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting to release the notification row lock");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Notification row-lock test was interrupted", exception);
        }
    }

    private UUID outboxIdFor(UUID submissionId) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM notification_outbox WHERE submission_id = ?",
                UUID.class,
                submissionId);
    }

    private void assertRetryDelay(UUID outboxId, long expectedSeconds) {
        assertThat(jdbcTemplate.queryForObject("""
                SELECT EXTRACT(EPOCH FROM (available_at - updated_at))::numeric
                FROM notification_outbox
                WHERE id = ?
                """, java.math.BigDecimal.class, outboxId))
                .isEqualByComparingTo(Long.toString(expectedSeconds));
    }

    private void makeOutboxAvailable(UUID outboxId) {
        jdbcTemplate.update("""
                UPDATE notification_outbox
                SET available_at = CURRENT_TIMESTAMP - INTERVAL '1 second'
                WHERE id = ?
                """, outboxId);
    }

    private long countTenantSubmissions(UUID tenantId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM submissions WHERE tenant_id = ?", Long.class, tenantId);
    }

    private long countTenantOutbox(UUID tenantId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM notification_outbox WHERE tenant_id = ?", Long.class, tenantId);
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
