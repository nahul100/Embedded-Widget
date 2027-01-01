package com.flyrank.platform.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.flyrank.platform.ai.provider.AIProvider;
import com.flyrank.platform.auth.security.PlatformUserPrincipal;
import com.flyrank.platform.dashboard.leads.LeadAnalytics;
import com.flyrank.platform.dashboard.leads.LeadAnalyticsService;
import com.flyrank.platform.dashboard.leads.LeadDetails;
import com.flyrank.platform.dashboard.leads.LeadFilters;
import com.flyrank.platform.dashboard.leads.LeadManagementService;
import com.flyrank.platform.dashboard.leads.LeadNotFoundException;
import com.flyrank.platform.dashboard.leads.LeadPage;
import com.flyrank.platform.membership.MembershipRole;
import com.flyrank.platform.membership.TenantMembership;
import com.flyrank.platform.membership.TenantMembershipRepository;
import com.flyrank.platform.notification.EmailNotificationProvider;
import com.flyrank.platform.notification.WebhookNotificationProvider;
import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.tenant.TenantRepository;
import com.flyrank.platform.user.PlatformUser;
import com.flyrank.platform.user.PlatformUserRepository;
import com.flyrank.platform.support.TestPostgresDatabaseInitializer;

@SpringBootTest(properties = {
        "spring.jpa.open-in-view=false",
        "app.ai.poll-interval-ms=3600000",
        "app.notifications.poll-interval-ms=3600000"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestPostgresDatabaseInitializer.class)
@Tag("integration")
class LeadDashboardTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private PlatformUserRepository userRepository;

    @Autowired
    private TenantMembershipRepository membershipRepository;

    @Autowired
    private LeadManagementService leadManagementService;

    @Autowired
    private LeadAnalyticsService leadAnalyticsService;

    @MockitoBean
    private AIProvider aiProvider;

    @MockitoBean
    private EmailNotificationProvider emailNotificationProvider;

    @MockitoBean
    private WebhookNotificationProvider webhookNotificationProvider;

    private final List<UUID> tenantIds = new ArrayList<>();
    private final List<UUID> userIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        tenantRepository.deleteAllById(tenantIds);
        tenantIds.clear();
        userRepository.deleteAllById(userIds);
        userIds.clear();
    }

    @Test
    void listFiltersByTenantWidgetSearchAndDateAndPaginates() {
        Fixture fixture = fixture("Primary tenant");
        UUID widgetId = createWidget(fixture.tenantId(), "Contact");
        UUID otherWidgetId = createWidget(fixture.tenantId(), "Careers");
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        UUID first = createSubmission(widgetId, fixture.tenantId(), "alice@example.test",
                "Interested in a plan", "received", today.atStartOfDay().atOffset(ZoneOffset.UTC));
        createSubmission(widgetId, fixture.tenantId(), "bob@example.test",
                "Interested in support", "processed", today.minusDays(2).atStartOfDay().atOffset(ZoneOffset.UTC));
        createSubmission(otherWidgetId, fixture.tenantId(), "alice@example.test",
                "Interested in a plan", "received", today.atStartOfDay().atOffset(ZoneOffset.UTC));

        LeadFilters filters = new LeadFilters(
                "alice@example.test", widgetId, today.minusDays(1), today,
                "received", "", "", "", "DESC");
        LeadPage result = leadManagementService.getLeads(fixture.userId(), fixture.session(), filters, null, 20);

        assertThat(result.leads()).hasSize(1);
        assertThat(result.hasPrevious()).isFalse();
        assertThat(result.hasNext()).isFalse();
        assertThat(result.leads().getFirst().id()).isEqualTo(first);
        assertThat(result.leads().getFirst().analysisStatus()).isEqualTo("NOT_QUEUED");
    }

    @Test
    void analyticsUsesDateRangeAndHandlesEmptyPeriodsAndMissingAnalysis() {
        Fixture fixture = fixture("Analytics tenant");
        UUID widgetId = createWidget(fixture.tenantId(), "Contact");
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        UUID completed = createSubmission(widgetId, fixture.tenantId(), "one@example.test",
                "Need help", "received", today.atStartOfDay().atOffset(ZoneOffset.UTC));
        UUID failed = createSubmission(widgetId, fixture.tenantId(), "two@example.test",
                "Request pricing", "processed", today.minusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC));
        UUID pending = createSubmission(widgetId, fixture.tenantId(), "pending@example.test",
                "Pending enquiry", "received", today.atStartOfDay().atOffset(ZoneOffset.UTC));
        UUID processing = createSubmission(widgetId, fixture.tenantId(), "processing@example.test",
                "Processing enquiry", "processing", today.minusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC));
        UUID skipped = createSubmission(widgetId, fixture.tenantId(), "skipped@example.test",
                "Skipped enquiry", "received", today.atStartOfDay().atOffset(ZoneOffset.UTC));
        insertAnalysis(fixture.tenantId(), completed, "COMPLETED",
                "{\"category\":\"Support\",\"intent\":\"Help\",\"summary\":\"Asked for help\",\"priority\":\"HIGH\"}");
        insertAnalysis(fixture.tenantId(), failed, "FAILED", null);
        insertAnalysis(fixture.tenantId(), pending, "PENDING", null);
        insertAnalysis(fixture.tenantId(), processing, "PROCESSING", null);
        insertAnalysis(fixture.tenantId(), skipped, "SKIPPED", null);

        LeadFilters unqueued = new LeadFilters("", null, today.minusDays(2), today,
                "", "", "", "NOT_QUEUED", "DESC");
        LeadPage noMissingRows = leadManagementService.getLeads(
                fixture.userId(), fixture.session(), unqueued, null, 20);
        LeadFilters failedFilter = new LeadFilters("", null, today.minusDays(2), today,
                "", "", "", "FAILED", "DESC");
        LeadPage failedRows = leadManagementService.getLeads(
                fixture.userId(), fixture.session(), failedFilter, null, 20);

        assertThat(noMissingRows.leads()).isEmpty();
        assertThat(failedRows.leads()).hasSize(1);
        assertThat(failedRows.leads().getFirst().category()).isNull();

        LeadAnalytics analytics = leadAnalyticsService.getAnalytics(
                fixture.userId(), fixture.session(), today.minusDays(1), today);
        assertThat(analytics.totalSubmissions()).isEqualTo(5);
        assertThat(analytics.newSubmissions()).isEqualTo(5);
        assertThat(analytics.analysisCompletionRate()).isEqualTo(50.0);
        assertThat(analytics.analysisFailureRate()).isEqualTo(50.0);
        assertThat(analytics.aiPendingCount()).isEqualTo(1);
        assertThat(analytics.aiProcessingCount()).isEqualTo(1);
        assertThat(analytics.aiSkippedCount()).isEqualTo(1);
        assertThat(analytics.dailyLeads()).hasSize(2)
                .extracting(day -> day.count()).containsExactly(2L, 3L);
        assertThat(analytics.aiPriorities()).singleElement()
                .extracting(slice -> slice.label()).isEqualTo("HIGH");

        LeadAnalytics empty = leadAnalyticsService.getAnalytics(
                fixture.userId(), fixture.session(), today.plusDays(2), today.plusDays(3));
        assertThat(empty.newSubmissions()).isZero();
        assertThat(empty.analysisCompletionRate()).isZero();
        assertThat(empty.analysisFailureRate()).isZero();
        assertThat(empty.aiPendingCount()).isZero();
        assertThat(empty.aiProcessingCount()).isZero();
        assertThat(empty.aiSkippedCount()).isZero();
        assertThat(empty.dailyLeads()).extracting(day -> day.count()).containsExactly(0L, 0L);
    }

    @Test
    void tenantIsolationAppliesToListDetailAndAnalytics() {
        Fixture first = fixture("Tenant A");
        Fixture second = fixture("Tenant B");
        UUID firstWidget = createWidget(first.tenantId(), "Private widget");
        UUID privateLead = createSubmission(firstWidget, first.tenantId(), "private@example.test",
                "Private note", "received", OffsetDateTime.now(ZoneOffset.UTC));

        LeadFilters filters = new LeadFilters("", null, LocalDate.now(ZoneOffset.UTC).minusDays(1),
                LocalDate.now(ZoneOffset.UTC), "", "", "", "", "DESC");
        LeadPage secondPage = leadManagementService.getLeads(
                second.userId(), second.session(), filters, null, 20);
        LeadAnalytics secondAnalytics = leadAnalyticsService.getAnalytics(
                second.userId(), second.session(), filters.fromDate(), filters.toDate());

        assertThat(secondPage.leads()).isEmpty();
        assertThat(secondAnalytics.totalSubmissions()).isZero();
        assertThatThrownBy(() -> leadManagementService.getLead(
                second.userId(), second.session(), privateLead))
                .isInstanceOf(LeadNotFoundException.class);
    }

    @Test
    void httpLeadDetailAndCsvExportDoNotExposeAnotherTenantsLead() throws Exception {
        Fixture leadOwner = fixture("HTTP private tenant");
        Fixture requestingOwner = fixture("HTTP other tenant");
        UUID widgetId = createWidget(leadOwner.tenantId(), "Private widget");
        String privateEmail = "http-private-" + UUID.randomUUID() + "@example.test";
        UUID privateLead = createSubmission(
                widgetId, leadOwner.tenantId(), privateEmail, "Private enquiry", "received",
                OffsetDateTime.now(ZoneOffset.UTC));
        PlatformUserPrincipal principal = principal(requestingOwner);

        mockMvc.perform(get("/dashboard/submissions/{id}", privateLead)
                        .session(requestingOwner.session())
                        .with(user(principal)))
                .andExpect(status().isNotFound());

        var exportResult = mockMvc.perform(get("/dashboard/submissions/export.csv")
                        .session(requestingOwner.session())
                        .with(user(principal))
                        .param("search", privateEmail))
                .andExpect(request().asyncStarted())
                .andReturn();
        mockMvc.perform(asyncDispatch(exportResult))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(privateEmail))));
    }

    @Test
    void dashboardAllowsAdminAndDeniesMemberOverHttp() throws Exception {
        Fixture admin = fixture("HTTP admin tenant", MembershipRole.ADMIN);
        UUID adminWidget = createWidget(admin.tenantId(), "Admin widget");
        UUID adminLead = createSubmission(
                adminWidget, admin.tenantId(), "admin-lead@example.test", "Admin enquiry", "received",
                OffsetDateTime.now(ZoneOffset.UTC));
        PlatformUserPrincipal adminPrincipal = principal(admin);

        mockMvc.perform(get("/dashboard/submissions")
                        .session(admin.session())
                        .with(user(adminPrincipal)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/dashboard/submissions/{id}", adminLead)
                        .session(admin.session())
                        .with(user(adminPrincipal)))
                .andExpect(status().isOk());

        var adminExport = mockMvc.perform(get("/dashboard/submissions/export.csv")
                        .session(admin.session())
                        .with(user(adminPrincipal)))
                .andExpect(request().asyncStarted())
                .andReturn();
        mockMvc.perform(asyncDispatch(adminExport))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("admin-lead@example.test")));

        Fixture member = fixture("HTTP member tenant", MembershipRole.MEMBER);
        UUID memberWidget = createWidget(member.tenantId(), "Member widget");
        UUID memberLead = createSubmission(
                memberWidget, member.tenantId(), "member-lead@example.test", "Member enquiry", "received",
                OffsetDateTime.now(ZoneOffset.UTC));
        PlatformUserPrincipal memberPrincipal = principal(member);

        mockMvc.perform(get("/dashboard/submissions")
                        .session(member.session())
                        .with(user(memberPrincipal)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/dashboard/submissions/{id}", memberLead)
                        .session(member.session())
                        .with(user(memberPrincipal)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/dashboard/submissions/export.csv")
                        .session(member.session())
                        .with(user(memberPrincipal)))
                .andExpect(status().isForbidden());
    }

    @Test
    void cursorPaginationTraversesTiedTimestampsAndSupportsPreviousNavigation() {
        Fixture fixture = fixture("Cursor tenant");
        UUID widgetId = createWidget(fixture.tenantId(), "Contact");
        OffsetDateTime submittedAt = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1);
        for (int index = 0; index < 21; index++) {
            createSubmission(widgetId, fixture.tenantId(), "cursor-" + index + "@example.test",
                    "Cursor lead " + index, "received", submittedAt);
        }

        LeadFilters filters = new LeadFilters("", widgetId, LocalDate.now(ZoneOffset.UTC).minusDays(1),
                LocalDate.now(ZoneOffset.UTC), "", "", "", "", "DESC");
        LeadPage firstPage = leadManagementService.getLeads(
                fixture.userId(), fixture.session(), filters, null, 10);
        LeadPage secondPage = leadManagementService.getLeads(
                fixture.userId(), fixture.session(), filters, firstPage.nextCursor(), 10);
        LeadPage thirdPage = leadManagementService.getLeads(
                fixture.userId(), fixture.session(), filters, secondPage.nextCursor(), 10);
        LeadPage previousPage = leadManagementService.getLeads(
                fixture.userId(), fixture.session(), filters, secondPage.previousCursor(), 10);

        assertThat(firstPage.leads()).hasSize(10);
        assertThat(firstPage.hasPrevious()).isFalse();
        assertThat(firstPage.hasNext()).isTrue();
        assertThat(secondPage.leads()).hasSize(10);
        assertThat(secondPage.hasPrevious()).isTrue();
        assertThat(secondPage.hasNext()).isTrue();
        assertThat(thirdPage.leads()).hasSize(1);
        assertThat(thirdPage.hasNext()).isFalse();
        assertThat(previousPage.leads()).extracting(lead -> lead.id())
                .containsExactlyElementsOf(firstPage.leads().stream().map(lead -> lead.id()).toList());
        assertThat(java.util.stream.Stream.of(firstPage, secondPage, thirdPage)
                .flatMap(page -> page.leads().stream())
                .map(lead -> lead.id())
                .distinct())
                .hasSize(21);
    }

    @Test
    void searchIncludesApprovedFieldsOnlyAndTreatsLikeWildcardsLiterally() {
        Fixture fixture = fixture("Search tenant");
        UUID widgetId = createWidget(fixture.tenantId(), "Searchable widget");
        UUID approved = jdbcTemplate.queryForObject("""
                INSERT INTO submissions (tenant_id, widget_id, payload, status)
                VALUES (?, ?, ?::jsonb, 'received')
                RETURNING id
                """, UUID.class, fixture.tenantId(), widgetId,
                """
                {"email":"approved@example.test","message":"Needle in approved 100% text"}
                """);
        jdbcTemplate.update("""
                INSERT INTO submissions (tenant_id, widget_id, payload, status)
                VALUES (?, ?, ?::jsonb, 'received')
                """, fixture.tenantId(), widgetId,
                """
                {"email":"other@example.test","message":"ordinary note",
                 "private_note":"Needle in an unapproved field"}
                """);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        LeadFilters unapprovedFieldSearch = new LeadFilters(
                "Needle", widgetId, today.minusDays(1), today, "", "", "", "", "DESC");
        LeadPage unapprovedResults = leadManagementService.getLeads(
                fixture.userId(), fixture.session(), unapprovedFieldSearch, null, 20);
        LeadFilters wildcardSearch = new LeadFilters(
                "100%", widgetId, today.minusDays(1), today, "", "", "", "", "DESC");
        LeadPage wildcardResults = leadManagementService.getLeads(
                fixture.userId(), fixture.session(), wildcardSearch, null, 20);

        assertThat(unapprovedResults.leads()).extracting(lead -> lead.id())
                .containsExactly(approved);
        assertThat(wildcardResults.leads()).extracting(lead -> lead.id())
                .containsExactly(approved);
    }

    @Test
    void csvExportFetchesAcrossKeysetBatchesWithoutSkippingRows() throws Exception {
        Fixture fixture = fixture("CSV cursor tenant");
        UUID widgetId = createWidget(fixture.tenantId(), "Contact");
        OffsetDateTime submittedAt = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1);
        jdbcTemplate.batchUpdate("""
                INSERT INTO submissions (tenant_id, widget_id, payload, status, submitted_at)
                VALUES (?, ?, ?::jsonb, 'received', ?)
                """, new org.springframework.jdbc.core.BatchPreparedStatementSetter() {
            @Override
            public void setValues(java.sql.PreparedStatement statement, int index) throws java.sql.SQLException {
                statement.setObject(1, fixture.tenantId());
                statement.setObject(2, widgetId);
                statement.setString(3, "{\"email\":\"batch-" + index + "@example.test\",\"message\":\"Batch row\"}");
                statement.setObject(4, submittedAt);
            }

            @Override
            public int getBatchSize() {
                return 502;
            }
        });

        LeadFilters filters = new LeadFilters("", widgetId, LocalDate.now(ZoneOffset.UTC).minusDays(1),
                LocalDate.now(ZoneOffset.UTC), "", "", "", "", "DESC");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        leadManagementService.exportCsv(fixture.userId(), fixture.session(), filters).writeTo(output);

        String csv = output.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv.lines().count()).isEqualTo(503);
        assertThat(csv).contains("batch-0@example.test", "batch-501@example.test");
    }

    @Test
    void leadDetailOmitsSensitivePayloadFieldsAndCsvNeutralizesFormulas() throws Exception {
        Fixture fixture = fixture("CSV tenant");
        UUID widgetId = createWidget(fixture.tenantId(), "Contact");
        UUID submissionId = jdbcTemplate.queryForObject("""
                INSERT INTO submissions (tenant_id, widget_id, payload, status)
                VALUES (?, ?, ?::jsonb, 'received')
                RETURNING id
                """, UUID.class, fixture.tenantId(), widgetId,
                """
                {"name":"=HYPERLINK(\\"https://bad.example\\")",
                 "email":"lead@example.test",
                 "phone":"+1-555-0100",
                 "message":"=2+2",
                 "password":"do-not-show",
                 "client_secret":"also-do-not-show",
                 "ssn":"123-45-6789",
                 "credit_card":"4111111111111111",
                 "salary":"$250000",
                 "private_address":"12 Hidden Lane",
                 "custom_secret_field":"hidden"}
                """);

        LeadDetails detail = leadManagementService.getLead(
                fixture.userId(), fixture.session(), submissionId);
        assertThat(detail.fields()).extracting(field -> field.name())
                .contains("name", "email", "phone", "message")
                .doesNotContain("password", "client_secret", "ssn",
                        "credit_card", "salary", "private_address", "custom_secret_field");
        assertThat(detail.customerPhone()).isEqualTo("+1-555-0100");

        LeadFilters filters = new LeadFilters("", null, LocalDate.now(ZoneOffset.UTC).minusDays(1),
                LocalDate.now(ZoneOffset.UTC), "", "", "", "", "DESC");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        leadManagementService.exportCsv(fixture.userId(), fixture.session(), filters).writeTo(output);
        String csv = output.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).contains("\"'=HYPERLINK")
                .contains("\"'=2+2\"")
                .doesNotContain("do-not-show", "also-do-not-show");
    }

    @Test
    void dashboardPagesRenderForActiveOwner() throws Exception {
        Fixture fixture = fixture("UI tenant");
        UUID widgetId = createWidget(fixture.tenantId(), "Contact");
        UUID submissionId = createSubmission(widgetId, fixture.tenantId(), "ui@example.test",
                "<script>alert(1)</script>", "received", OffsetDateTime.now(ZoneOffset.UTC));
        PlatformUser user = userRepository.findById(fixture.userId()).orElseThrow();
        PlatformUserPrincipal principal = new PlatformUserPrincipal(
                user.getId(), user.getEmail(), user.getPasswordHash());

        mockMvc.perform(get("/dashboard/submissions")
                        .session(fixture.session())
                        .with(user(principal)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/dashboard/submissions/{id}", submissionId)
                        .session(fixture.session())
                        .with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("&lt;script&gt;")))
                .andExpect(content().string(not(containsString("<script>alert"))));
        mockMvc.perform(get("/dashboard/analytics")
                        .session(fixture.session())
                        .with(user(principal)))
                .andExpect(status().isOk());
    }

    private Fixture fixture(String name) {
        return fixture(name, MembershipRole.OWNER);
    }

    private Fixture fixture(String name, MembershipRole role) {
        String unique = UUID.randomUUID().toString();
        Tenant tenant = tenantRepository.saveAndFlush(new Tenant(name + " " + unique, "lead-" + unique));
        tenantIds.add(tenant.getId());
        PlatformUser owner = userRepository.saveAndFlush(new PlatformUser(
                "owner-" + unique + "@example.test", "test-password-hash", "Lead dashboard owner"));
        userIds.add(owner.getId());
        TenantMembership membership = new TenantMembership(tenant, owner);
        membership.setRole(role);
        membershipRepository.saveAndFlush(membership);
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("activeTenantId", tenant.getId());
        return new Fixture(tenant.getId(), owner.getId(), session);
    }

    private PlatformUserPrincipal principal(Fixture fixture) {
        PlatformUser user = userRepository.findById(fixture.userId()).orElseThrow();
        return new PlatformUserPrincipal(user.getId(), user.getEmail(), user.getPasswordHash());
    }

    private UUID createWidget(UUID tenantId, String name) {
        String slug = "widget-" + UUID.randomUUID();
        return jdbcTemplate.queryForObject("""
                INSERT INTO widgets (tenant_id, name, slug, configuration)
                VALUES (?, ?, ?, '{}'::jsonb)
                RETURNING id
                """, UUID.class, tenantId, name, slug);
    }

    private UUID createSubmission(
            UUID widgetId,
            UUID tenantId,
            String email,
            String message,
            String status,
            OffsetDateTime submittedAt) {
        String payload = """
                {"name":"Dashboard lead","email":"%s","message":"%s"}
                """.formatted(email, message.replace("\"", "\\\""));
        return jdbcTemplate.queryForObject("""
                INSERT INTO submissions (tenant_id, widget_id, payload, status, submitted_at)
                VALUES (?, ?, ?::jsonb, ?, ?)
                RETURNING id
                """, UUID.class, tenantId, widgetId, payload, status, submittedAt);
    }

    private void insertAnalysis(UUID tenantId, UUID submissionId, String status, String result) {
        jdbcTemplate.update("""
                INSERT INTO lead_analysis (tenant_id, submission_id, status, analysis_result)
                VALUES (?, ?, ?, ?::jsonb)
                """, tenantId, submissionId, status, result);
    }

    private record Fixture(UUID tenantId, UUID userId, MockHttpSession session) {
    }
}
