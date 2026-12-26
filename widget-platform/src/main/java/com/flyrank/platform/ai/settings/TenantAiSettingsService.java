package com.flyrank.platform.ai.settings;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.servlet.http.HttpSession;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.tenant.service.TenantManagerAccessService;

@Service
public class TenantAiSettingsService {

    private static final String PRIVACY_DISCLOSURE_VERSION = "v1";

    private final TenantAiSettingsRepository settingsRepository;
    private final TenantManagerAccessService accessService;
    private final JdbcTemplate jdbcTemplate;

    public TenantAiSettingsService(
            TenantAiSettingsRepository settingsRepository,
            TenantManagerAccessService accessService,
            JdbcTemplate jdbcTemplate) {
        this.settingsRepository = settingsRepository;
        this.accessService = accessService;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public TenantAiSettingsView getSettings(UUID userId, HttpSession session) {
        Tenant tenant = accessService.requireOwnerOrAdmin(userId, session);
        return settingsRepository.findById(tenant.getId())
                .map(settings -> new TenantAiSettingsView(
                        settings.isEnabled(),
                        settings.getMonthlyBudgetUsd(),
                        settings.isPrivacyDisclosureAccepted(),
                        settings.getPrivacyDisclosureVersion()))
                .orElseGet(() -> new TenantAiSettingsView(false, BigDecimal.ZERO, false, null));
    }

    @Transactional
    public void updateSettings(
            UUID userId,
            HttpSession session,
            boolean enabled,
            BigDecimal monthlyBudgetUsd,
            boolean privacyDisclosureAccepted) {
        if (monthlyBudgetUsd == null || monthlyBudgetUsd.signum() < 0
                || monthlyBudgetUsd.scale() > 6 || monthlyBudgetUsd.precision() > 12) {
            throw new IllegalArgumentException("Monthly AI budget is invalid");
        }
        Tenant tenant = accessService.requireOwnerOrAdmin(userId, session);
        if (enabled && !privacyDisclosureAccepted) {
            throw new IllegalArgumentException("Privacy disclosure acceptance is required");
        }
        UUID tenantId = tenant.getId();
        jdbcTemplate.update("""
                INSERT INTO tenant_ai_settings (
                    tenant_id, enabled, monthly_budget_usd,
                    privacy_disclosure_accepted, privacy_disclosure_version, privacy_disclosed_at
                )
                VALUES (?, ?, ?, ?, ?, CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE NULL END)
                ON CONFLICT (tenant_id) DO UPDATE
                SET enabled = EXCLUDED.enabled,
                    monthly_budget_usd = EXCLUDED.monthly_budget_usd,
                    privacy_disclosure_accepted = EXCLUDED.privacy_disclosure_accepted,
                    privacy_disclosure_version = EXCLUDED.privacy_disclosure_version,
                    privacy_disclosed_at = EXCLUDED.privacy_disclosed_at,
                    updated_at = CURRENT_TIMESTAMP
                """,
                tenantId,
                enabled,
                monthlyBudgetUsd,
                enabled && privacyDisclosureAccepted,
                enabled && privacyDisclosureAccepted ? PRIVACY_DISCLOSURE_VERSION : null,
                enabled && privacyDisclosureAccepted);
    }
}
