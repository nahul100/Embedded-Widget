package com.flyrank.platform.ai.analysis;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.servlet.http.HttpSession;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.flyrank.platform.membership.MembershipRole;
import com.flyrank.platform.membership.TenantMembershipRepository;
import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.tenant.service.TenantContextService;

@Service
public class HistoricalLeadAnalysisBackfillService {

    public static final int DEFAULT_LIMIT = 100;
    public static final int MAX_LIMIT = 500;

    private final JdbcTemplate jdbcTemplate;
    private final TenantContextService tenantContextService;
    private final TenantMembershipRepository membershipRepository;

    public HistoricalLeadAnalysisBackfillService(
            JdbcTemplate jdbcTemplate,
            TenantContextService tenantContextService,
            TenantMembershipRepository membershipRepository) {
        this.jdbcTemplate = jdbcTemplate;
        this.tenantContextService = tenantContextService;
        this.membershipRepository = membershipRepository;
    }

    @Transactional(readOnly = true)
    public int eligibleLeadCount(UUID tenantId) {
        if (tenantId == null) {
            return 0;
        }
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM submissions s
                LEFT JOIN lead_analysis a
                    ON a.tenant_id = s.tenant_id AND a.submission_id = s.id
                WHERE s.tenant_id = ?
                  AND (a.id IS NULL OR a.status = 'SKIPPED')
                """,
                Integer.class,
                tenantId);
        return count == null ? 0 : count;
    }

    @Transactional
    public int requestBackfill(
            UUID userId,
            HttpSession session,
            boolean confirmed,
            int limit) {
        if (!confirmed) {
            throw new IllegalArgumentException("Explicit historical analysis consent is required");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("Backfill limit must be between 1 and " + MAX_LIMIT);
        }

        Tenant tenant = tenantContextService.getActiveTenant(userId, session)
                .orElseThrow(() -> new AccessDeniedException("Active organization is required"));
        MembershipRole role = membershipRepository
                .findByTenant_IdAndUser_Id(tenant.getId(), userId)
                .map(membership -> membership.getRole())
                .orElseThrow(() -> new AccessDeniedException("Organization membership is required"));
        if (role != MembershipRole.OWNER) {
            throw new AccessDeniedException("Only the organization owner can request historical AI analysis");
        }

        TenantAiSettings settings = jdbcTemplate.query("""
                SELECT enabled, monthly_budget_usd, privacy_disclosure_accepted
                FROM tenant_ai_settings
                WHERE tenant_id = ?
                FOR UPDATE
                """,
                resultSet -> resultSet.next()
                        ? new TenantAiSettings(
                                resultSet.getBoolean("enabled"),
                                resultSet.getBigDecimal("monthly_budget_usd"),
                                resultSet.getBoolean("privacy_disclosure_accepted"))
                        : null,
                tenant.getId());
        if (settings == null || !settings.enabled() || !settings.privacyDisclosureAccepted()) {
            throw new IllegalStateException(
                    "AI analysis and its privacy disclosure must be enabled before backfill");
        }
        if (settings.monthlyBudgetUsd().signum() <= 0) {
            throw new IllegalStateException("A positive monthly AI budget is required");
        }

        BigDecimal usedThisMonth = jdbcTemplate.queryForObject("""
                SELECT COALESCE(
                    SUM(reserved_cost_usd + confirmed_cost_usd + unknown_cost_usd),
                    0
                )
                FROM ai_usage
                WHERE tenant_id = ?
                  AND created_at >= date_trunc('month', CURRENT_TIMESTAMP)
                """,
                BigDecimal.class,
                tenant.getId());
        if (usedThisMonth != null
                && usedThisMonth.compareTo(settings.monthlyBudgetUsd()) >= 0) {
            throw new IllegalStateException("The monthly AI budget is exhausted");
        }

        Integer queued = jdbcTemplate.query("""
                WITH candidates AS (
                    SELECT s.id
                    FROM submissions s
                    LEFT JOIN lead_analysis a
                        ON a.tenant_id = s.tenant_id AND a.submission_id = s.id
                    WHERE s.tenant_id = ?
                      AND (a.id IS NULL OR a.status = 'SKIPPED')
                    ORDER BY s.submitted_at DESC
                    LIMIT ?
                )
                INSERT INTO lead_analysis (
                    tenant_id, submission_id, status, attempts,
                    available_at, processing_started_at, last_error
                )
                SELECT ?, c.id, 'PENDING', 0, CURRENT_TIMESTAMP, NULL, NULL
                FROM candidates c
                ON CONFLICT (tenant_id, submission_id) DO UPDATE
                SET status = 'PENDING',
                    attempts = 0,
                    available_at = CURRENT_TIMESTAMP,
                    processing_started_at = NULL,
                    last_error = NULL,
                    updated_at = CURRENT_TIMESTAMP
                RETURNING id
                """,
                resultSet -> {
                    int count = 0;
                    while (resultSet.next()) {
                        count++;
                    }
                    return count;
                },
                tenant.getId(),
                limit,
                tenant.getId());
        return queued == null ? 0 : queued;
    }

    private record TenantAiSettings(
            boolean enabled,
            BigDecimal monthlyBudgetUsd,
            boolean privacyDisclosureAccepted) {
    }
}
