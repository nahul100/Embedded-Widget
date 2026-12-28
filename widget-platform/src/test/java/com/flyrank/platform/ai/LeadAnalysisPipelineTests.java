package com.flyrank.platform.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.flyrank.platform.ai.analysis.ClaimedLeadAnalysis;
import com.flyrank.platform.ai.analysis.LeadAnalysisClaimService;
import com.flyrank.platform.ai.analysis.LeadAnalysisLeaseService;
import com.flyrank.platform.ai.analysis.LeadAnalysisPreparationService;
import com.flyrank.platform.ai.analysis.LeadAnalysisStatusService;
import com.flyrank.platform.ai.analysis.LeadAnalysisWorker;
import com.flyrank.platform.ai.analysis.PreparedLeadAnalysis;
import com.flyrank.platform.ai.analysis.HistoricalLeadAnalysisBackfillService;
import com.flyrank.platform.ai.provider.AIProvider;
import com.flyrank.platform.ai.provider.AIRequest;
import com.flyrank.platform.ai.provider.AIResponse;
import com.flyrank.platform.notification.EmailNotificationProvider;
import com.flyrank.platform.notification.WebhookNotificationProvider;
import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.tenant.TenantRepository;
import com.flyrank.platform.widget.Widget;
import com.flyrank.platform.widget.WidgetRepository;
import com.flyrank.platform.membership.MembershipRole;
import com.flyrank.platform.membership.TenantMembership;
import com.flyrank.platform.membership.TenantMembershipRepository;
import com.flyrank.platform.user.PlatformUser;
import com.flyrank.platform.user.PlatformUserRepository;
import com.flyrank.platform.support.TestPostgresDatabaseInitializer;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.ai.poll-interval-ms=3600000",
        "app.ai.batch-size=1",
        "app.ai.max-attempts=3",
        "app.ai.retry-base-seconds=1",
        "app.ai.retry-max-seconds=30",
        "app.ai.pricing.input-usd-per-million=0.001",
        "app.ai.pricing.output-usd-per-million=0.01",
        "openai.encoding=o200k_base",
        "app.notifications.poll-interval-ms=3600000"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestPostgresDatabaseInitializer.class)
@Tag("integration")
class LeadAnalysisPipelineTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private WidgetRepository widgetRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private LeadAnalysisWorker worker;

    @Autowired
    private LeadAnalysisClaimService claimService;

    @Autowired
    private LeadAnalysisPreparationService preparationService;

    @Autowired
    private LeadAnalysisStatusService statusService;

    @Autowired
    private HistoricalLeadAnalysisBackfillService backfillService;

    @Autowired
    private TenantMembershipRepository membershipRepository;

    @Autowired
    private PlatformUserRepository platformUserRepository;

    @Autowired
    private LeadAnalysisLeaseService leaseService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private AIProvider aiProvider;

    @MockitoBean
    private EmailNotificationProvider emailNotificationProvider;

    @MockitoBean
    private WebhookNotificationProvider webhookNotificationProvider;

    private final List<UUID> tenantIds = new ArrayList<>();
    private final List<UUID> userIds = new ArrayList<>();

    @BeforeEach
    void setProviderIdentity() {
        when(aiProvider.providerName()).thenReturn("openai");
        when(aiProvider.modelName()).thenReturn("gpt-test-model");
    }

    @AfterEach
    void cleanUp() {
        tenantRepository.deleteAllById(tenantIds);
        tenantIds.clear();
        platformUserRepository.deleteAllById(userIds);
        userIds.clear();
    }

    @Test
    void successfulAnalysisStoresValidatedResultAndUsage() throws Exception {
        Tenant tenant = createTenant();
        enableAi(tenant, "1.000000");
        Widget widget = createWidget(tenant);
        UUID submissionId = createSubmission(widget, "lead-success");
        when(aiProvider.analyze(any(AIRequest.class))).thenAnswer(invocation -> {
            AIRequest request = invocation.getArgument(0);
            assertThat(request.enquiryText()).contains("Need an enterprise plan");
            assertThat(request.enquiryText()).doesNotContain("ada@example.test", "Ada Lovelace");
            return response(result("Support", "Purchase", "Potential enterprise customer", "HIGH"));
        });

        assertThat(analysisStatus(submissionId)).isEqualTo("PENDING");
        worker.processAvailableJobs();

        assertThat(analysisStatus(submissionId)).isEqualTo("COMPLETED");
        assertThat(analysisResult(submissionId).get("priority").asString()).isEqualTo("HIGH");
        assertThat(usageRows(submissionId)).isEqualTo(1);
        assertThat(usageStatus(submissionId)).isEqualTo("SUCCEEDED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT reserved_cost_usd + confirmed_cost_usd + unknown_cost_usd > 0 "
                        + "FROM ai_usage WHERE submission_id=?",
                Boolean.class,
                submissionId)).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT reserved_cost_usd FROM ai_usage WHERE submission_id=?",
                java.math.BigDecimal.class,
                submissionId)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT confirmed_cost_usd FROM ai_usage WHERE submission_id=?",
                java.math.BigDecimal.class,
                submissionId)).isPositive();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT estimated_input_tokens FROM ai_usage WHERE submission_id=?",
                Integer.class,
                submissionId)).isGreaterThan(64);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT input_tokens FROM ai_usage WHERE submission_id=?",
                Integer.class,
                submissionId)).isEqualTo(80);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT output_tokens FROM ai_usage WHERE submission_id=?",
                Integer.class,
                submissionId)).isEqualTo(40);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT pricing_version FROM ai_usage WHERE submission_id=?",
                String.class,
                submissionId)).hasSize(64);
        verify(aiProvider).analyze(any(AIRequest.class));
    }

    @Test
    void invalidAiOutputIsNotStoredAndAttemptIsRetried() throws Exception {
        Tenant tenant = createTenant();
        enableAi(tenant, "1.000000");
        Widget widget = createWidget(tenant);
        UUID submissionId = createSubmission(widget, "lead-invalid-output");
        when(aiProvider.analyze(any(AIRequest.class)))
                .thenReturn(response(resultMissingSummary()));

        worker.processAvailableJobs();

        assertThat(analysisStatus(submissionId)).isEqualTo("PENDING");
        assertThat(analysisResult(submissionId)).isNull();
        assertThat(usageRows(submissionId)).isEqualTo(1);
        assertThat(usageStatus(submissionId)).isEqualTo("FAILED");

        jdbcTemplate.update("""
                UPDATE lead_analysis SET available_at = CURRENT_TIMESTAMP - INTERVAL '1 second'
                WHERE submission_id = ?
                """, submissionId);
        when(aiProvider.analyze(any(AIRequest.class)))
                .thenReturn(response(result("Sales", "Purchase", "Asked about pricing", "MEDIUM")));
        worker.processAvailableJobs();

        assertThat(analysisStatus(submissionId)).isEqualTo("COMPLETED");
        assertThat(usageRows(submissionId)).isEqualTo(2);
    }

    @Test
    void providerFailureDoesNotFailPublicSubmissionAndRecordsAttempt() throws Exception {
        Tenant tenant = createTenant();
        enableAi(tenant, "1.000000");
        Widget widget = createWidget(tenant);
        when(aiProvider.analyze(any(AIRequest.class)))
                .thenThrow(new IllegalStateException("simulated provider timeout"));

        UUID submissionId = createSubmission(widget, "lead-provider-timeout");

        assertThat(submissionId).isNotNull();
        assertThat(analysisStatus(submissionId)).isEqualTo("PENDING");
        worker.processAvailableJobs();
        assertThat(analysisStatus(submissionId)).isEqualTo("PENDING");
        assertThat(usageRows(submissionId)).isEqualTo(1);
        assertThat(usageStatus(submissionId)).isEqualTo("UNRECONCILED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT unknown_cost_usd FROM ai_usage WHERE submission_id=?",
                java.math.BigDecimal.class,
                submissionId)).isPositive();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT reserved_cost_usd FROM ai_usage WHERE submission_id=?",
                java.math.BigDecimal.class,
                submissionId)).isZero();
    }

    @Test
    void disabledAiOrMissingEnquirySkipsWithoutCallingProvider() throws Exception {
        Tenant tenant = createTenant();
        enableAi(tenant, "1.000000");
        Widget widget = createWidget(tenant);
        createSubmission(widget, "lead-no-enquiry");
        jdbcTemplate.update("""
                UPDATE submissions SET payload = ?::jsonb
                WHERE widget_id = ?
                """, "{\"name\":\"Ada Lovelace\",\"email\":\"ada@example.test\"}", widget.getId());

        worker.processAvailableJobs();

        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM lead_analysis WHERE tenant_id = ?",
                String.class,
                tenant.getId())).isEqualTo("SKIPPED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM ai_usage WHERE tenant_id = ?",
                Integer.class,
                tenant.getId())).isZero();
    }

    @Test
    void concurrentBudgetReservationsAllowOnlyOneJobWithinTenantBudget() throws Exception {
        Tenant tenant = createTenant();
        enableAi(tenant, "0.000006");
        Widget widget = createWidget(tenant);
        UUID firstSubmission = createSubmission(widget, "lead-budget-a");
        UUID secondSubmission = createSubmission(widget, "lead-budget-b");
        List<ClaimedLeadAnalysis> jobs = claimService.claimBatch();
        List<ClaimedLeadAnalysis> otherBatch = claimService.claimBatch();
        List<ClaimedLeadAnalysis> allJobs = new ArrayList<>(jobs);
        allJobs.addAll(otherBatch);
        assertThat(allJobs).hasSize(2);
        assertThat(allJobs).extracting(ClaimedLeadAnalysis::submissionId)
                .containsExactlyInAnyOrder(firstSubmission, secondSubmission);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> prepareAfterBarrier(allJobs.get(0), ready, start));
            var second = executor.submit(() -> prepareAfterBarrier(allJobs.get(1), ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<Object> reservations = java.util.Arrays.asList(
                    first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertThat(reservations.stream().filter(value -> value != null)).hasSize(1);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM ai_usage WHERE tenant_id = ? AND status = 'PROCESSING'",
                    Integer.class,
                    tenant.getId())).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM lead_analysis WHERE tenant_id = ? AND status = 'SKIPPED'",
                    Integer.class,
                    tenant.getId())).isEqualTo(1);
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentWorkersClaimDistinctJobsAndJobsStayTenantScoped() throws Exception {
        Tenant firstTenant = createTenant();
        Tenant secondTenant = createTenant();
        enableAi(firstTenant, "1.000000");
        enableAi(secondTenant, "1.000000");
        UUID firstSubmission = createSubmission(createWidget(firstTenant), "lead-tenant-a");
        UUID secondSubmission = createSubmission(createWidget(secondTenant), "lead-tenant-b");
        UUID firstJobId = analysisIdFor(firstSubmission);
        UUID secondJobId = analysisIdFor(secondSubmission);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> claimAfterBarrier(ready, start));
            var second = executor.submit(() -> claimAfterBarrier(ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<ClaimedLeadAnalysis> claimed = new ArrayList<>();
            claimed.addAll(first.get(10, TimeUnit.SECONDS));
            claimed.addAll(second.get(10, TimeUnit.SECONDS));

            assertThat(claimed).extracting(ClaimedLeadAnalysis::id)
                    .containsExactlyInAnyOrder(firstJobId, secondJobId);
            assertThat(claimed).extracting(ClaimedLeadAnalysis::submissionId)
                    .containsExactlyInAnyOrder(firstSubmission, secondSubmission);
            assertThat(claimed).extracting(ClaimedLeadAnalysis::tenantId)
                    .containsExactlyInAnyOrder(firstTenant.getId(), secondTenant.getId());
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentAnalysisClaimSkipsAnEligibleRowLockedByAnotherTransaction() throws Exception {
        Tenant tenant = createTenant();
        enableAi(tenant, "1.000000");
        Widget widget = createWidget(tenant);
        UUID lockedSubmission = createSubmission(widget, "lead-locked-claim-a");
        UUID expectedSubmission = createSubmission(widget, "lead-locked-claim-b");
        UUID lockedJobId = analysisIdFor(lockedSubmission);
        UUID expectedJobId = analysisIdFor(expectedSubmission);
        jdbcTemplate.update("""
                UPDATE lead_analysis
                SET available_at = CURRENT_TIMESTAMP - INTERVAL '2 minutes'
                WHERE id = ?
                """, lockedJobId);
        jdbcTemplate.update("""
                UPDATE lead_analysis
                SET available_at = CURRENT_TIMESTAMP - INTERVAL '1 minute'
                WHERE id = ?
                """, expectedJobId);

        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<?> lockHolder = executor.submit(
                () -> holdAnalysisRowLock(lockedJobId, lockAcquired, releaseLock));
        Future<List<ClaimedLeadAnalysis>> claim = null;
        try {
            assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();
            claim = executor.submit(claimService::claimBatch);
            List<ClaimedLeadAnalysis> claimed = claim.get(2, TimeUnit.SECONDS);
            assertThat(claimed).extracting(ClaimedLeadAnalysis::id).containsExactly(expectedJobId);
            assertThat(claimed).extracting(ClaimedLeadAnalysis::submissionId)
                    .containsExactly(expectedSubmission);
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
    void reclaimedJobFencesOffStaleWorkerAndReleasesStaleUsageReservation() throws Exception {
        Tenant tenant = createTenant();
        enableAi(tenant, "1.000000");
        Widget widget = createWidget(tenant);
        UUID submissionId = createSubmission(widget, "lead-stale-worker");

        ClaimedLeadAnalysis staleJob = claimService.claimBatch().getFirst();
        PreparedLeadAnalysis staleAttempt = preparationService.prepare(staleJob);
        jdbcTemplate.update("""
                UPDATE lead_analysis
                SET processing_started_at = CURRENT_TIMESTAMP - INTERVAL '1 hour'
                WHERE id = ?
                """, staleJob.id());

        ClaimedLeadAnalysis currentJob = claimService.claimBatch().getFirst();
        PreparedLeadAnalysis currentAttempt = preparationService.prepare(currentJob);
        statusService.complete(
                staleAttempt,
                objectMapper.readTree(result("Support", "Purchase", "Stale result", "HIGH")),
                80,
                40,
                new java.math.BigDecimal("0.000001"));

        assertThat(currentJob.attempts()).isEqualTo(staleJob.attempts() + 1);
        assertThat(analysisStatus(submissionId)).isEqualTo("PROCESSING");
        assertThat(analysisResult(submissionId)).isNull();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM ai_usage WHERE id = ?",
                String.class,
                staleAttempt.usageId())).isEqualTo("UNRECONCILED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM ai_usage WHERE id = ?",
                String.class,
                currentAttempt.usageId())).isEqualTo("PROCESSING");
    }

    @Test
    void ownerCanExplicitlyBackfillPreviouslySkippedLeads() throws Exception {
        Tenant tenant = createTenant();
        Widget widget = createWidget(tenant);
        UUID submissionId = createSubmission(widget, "lead-historical-backfill");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM lead_analysis WHERE submission_id=?",
                Integer.class,
                submissionId)).isZero();

        PlatformUser owner = createOwner(tenant);
        enableAi(tenant, "1.000000");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("activeTenantId", tenant.getId());

        int queued = backfillService.requestBackfill(owner.getId(), session, true, 100);

        assertThat(queued).isEqualTo(1);
        assertThat(analysisStatus(submissionId)).isEqualTo("PENDING");
    }

    @Test
    void historicalBackfillRequiresPrivacyConsentAndPositiveBudget() throws Exception {
        Tenant tenant = createTenant();
        Widget widget = createWidget(tenant);
        createSubmission(widget, "lead-backfill-no-consent");
        PlatformUser owner = createOwner(tenant);

        jdbcTemplate.update("""
                INSERT INTO tenant_ai_settings (
                    tenant_id, enabled, monthly_budget_usd,
                    privacy_disclosure_accepted, privacy_disclosure_version, privacy_disclosed_at
                )
                VALUES (?, TRUE, 0, FALSE, NULL, NULL)
                """, tenant.getId());
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("activeTenantId", tenant.getId());

        assertThatThrownBy(() ->
                backfillService.requestBackfill(owner.getId(), session, true, 100))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("privacy disclosure");
    }

    @Test
    void leaseHeartbeatRenewsProcessingLeaseAndPreservesFencingToken() throws Exception {
        Tenant tenant = createTenant();
        enableAi(tenant, "1.000000");
        createSubmission(createWidget(tenant), "lead-lease-heartbeat");

        ClaimedLeadAnalysis job = claimService.claimBatch().getFirst();
        assertThat(leaseService.renew(job)).isTrue();

        jdbcTemplate.update("""
                UPDATE lead_analysis
                SET processing_started_at = CURRENT_TIMESTAMP - INTERVAL '10 seconds'
                WHERE id = ?
                """, job.id());
        assertThat(leaseService.renew(job)).isTrue();

        assertThat(jdbcTemplate.queryForObject("""
                SELECT attempts
                FROM lead_analysis
                WHERE id = ? AND status = 'PROCESSING'
                """, Integer.class, job.id())).isEqualTo(job.attempts());
        assertThat(claimService.claimBatch()).isEmpty();
    }

    private com.flyrank.platform.ai.analysis.PreparedLeadAnalysis prepareAfterBarrier(
            ClaimedLeadAnalysis job,
            CountDownLatch ready,
            CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new AssertionError("Timed out waiting to start concurrent budget reservations");
        }
        return preparationService.prepare(job);
    }

    private List<ClaimedLeadAnalysis> claimAfterBarrier(CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new AssertionError("Timed out waiting to start concurrent worker claims");
        }
        return claimService.claimBatch();
    }

    private void holdAnalysisRowLock(
            UUID analysisId,
            CountDownLatch lockAcquired,
            CountDownLatch releaseLock) {
        new TransactionTemplate(transactionManager).executeWithoutResult(transactionStatus -> {
            UUID locked = jdbcTemplate.queryForObject(
                    "SELECT id FROM lead_analysis WHERE id = ? FOR UPDATE",
                    UUID.class,
                    analysisId);
            assertThat(locked).isEqualTo(analysisId);
            lockAcquired.countDown();
            try {
                if (!releaseLock.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("Timed out waiting to release the analysis row lock");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Analysis row-lock test was interrupted", exception);
            }
        });
    }

    private UUID analysisIdFor(UUID submissionId) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM lead_analysis WHERE submission_id = ?",
                UUID.class,
                submissionId);
    }

    private Tenant createTenant() {
        String unique = UUID.randomUUID().toString();
        Tenant tenant = tenantRepository.saveAndFlush(new Tenant("AI tenant " + unique, "ai-" + unique));
        tenantIds.add(tenant.getId());
        return tenant;
    }

    private PlatformUser createOwner(Tenant tenant) {
        String unique = UUID.randomUUID().toString();
        PlatformUser owner = platformUserRepository.saveAndFlush(
                new PlatformUser(
                        "owner-" + unique + "@example.test",
                        "test-password-hash",
                        "AI Tenant Owner"));
        userIds.add(owner.getId());
        TenantMembership membership = new TenantMembership(tenant, owner);
        membership.setRole(MembershipRole.OWNER);
        membershipRepository.saveAndFlush(membership);
        return owner;
    }

    private void enableAi(Tenant tenant, String budget) {
        jdbcTemplate.update("""
                INSERT INTO tenant_ai_settings (
                    tenant_id, enabled, monthly_budget_usd,
                    privacy_disclosure_accepted, privacy_disclosure_version, privacy_disclosed_at
                )
                VALUES (?, TRUE, ?::numeric, TRUE, 'v1', CURRENT_TIMESTAMP)
                """, tenant.getId(), budget);
    }

    private Widget createWidget(Tenant tenant) throws Exception {
        String unique = UUID.randomUUID().toString();
        ObjectNode configuration = (ObjectNode) objectMapper.readTree("""
                {
                  "title":"Contact Us",
                  "description":"Send us a message",
                  "submitButtonLabel":"Send",
                  "theme":{"primaryColor":"#2563eb","backgroundColor":"#ffffff","textColor":"#111827"},
                  "fields":[
                    {"name":"name","label":"Full Name","type":"text","required":true},
                    {"name":"email","label":"Email","type":"email","required":true},
                    {"name":"message","label":"Message","type":"textarea","required":true}
                  ]
                }
                """);
        UUID widgetId = jdbcTemplate.queryForObject(
                "INSERT INTO widgets (tenant_id, name, slug, configuration) VALUES (?, ?, ?, ?::jsonb) RETURNING id",
                UUID.class,
                tenant.getId(),
                "AI contact",
                "ai-contact-" + unique,
                configuration.toString());
        return widgetRepository.findById(widgetId).orElseThrow();
    }

    private UUID createSubmission(Widget widget, String key) throws Exception {
        MvcResult result = mockMvc.perform(post("/public/v1/widgets/{id}/submissions", widget.getPublicId())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Ada Lovelace","email":"ada@example.test",
                                 "message":"Need an enterprise plan; call me at +1 415 555 0133"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString())
                .get("id").asString());
    }

    private String analysisStatus(UUID submissionId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM lead_analysis WHERE submission_id = ?",
                String.class,
                submissionId);
    }

    private tools.jackson.databind.JsonNode analysisResult(UUID submissionId) throws Exception {
        String json = jdbcTemplate.queryForObject(
                "SELECT analysis_result::text FROM lead_analysis WHERE submission_id = ?",
                String.class,
                submissionId);
        return json == null ? null : objectMapper.readTree(json);
    }

    private int usageRows(UUID submissionId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM ai_usage WHERE submission_id = ?",
                Integer.class,
                submissionId);
    }

    private String usageStatus(UUID submissionId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM ai_usage WHERE submission_id = ? ORDER BY created_at DESC LIMIT 1",
                String.class,
                submissionId);
    }

    private AIResponse response(String json) throws Exception {
        return new AIResponse(objectMapper.readTree(json), 80, 40);
    }

    private String result(String category, String intent, String summary, String priority) {
        try {
            return objectMapper.writeValueAsString(objectMapper.createObjectNode()
                    .put("category", category)
                    .put("intent", intent)
                    .put("summary", summary)
                    .put("priority", priority));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private String resultMissingSummary() {
        try {
            return objectMapper.writeValueAsString(objectMapper.createObjectNode()
                    .put("category", "Support")
                    .put("intent", "Help")
                    .put("priority", "HIGH"));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
