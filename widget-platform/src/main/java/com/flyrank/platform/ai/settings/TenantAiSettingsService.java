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
                        settings.isEnabled(), settings.getMonthlyBudgetUsd()))
                .orElseGet(() -> new TenantAiSettingsView(false, BigDecimal.ZERO));
    }

    @Transactional
    public void updateSettings(
            UUID userId,
            HttpSession session,
            boolean enabled,
            BigDecimal monthlyBudgetUsd) {
        if (monthlyBudgetUsd == null || monthlyBudgetUsd.signum() < 0
                || monthlyBudgetUsd.scale() > 6 || monthlyBudgetUsd.precision() > 12) {
            throw new IllegalArgumentException("Monthly AI budget is invalid");
        }
        Tenant tenant = accessService.requireOwnerOrAdmin(userId, session);
        UUID tenantId = tenant.getId();
        jdbcTemplate.update("""
                INSERT INTO tenant_ai_settings (tenant_id, enabled, monthly_budget_usd)
                VALUES (?, ?, ?)
                ON CONFLICT (tenant_id) DO UPDATE
                SET enabled = EXCLUDED.enabled,
                    monthly_budget_usd = EXCLUDED.monthly_budget_usd,
                    updated_at = CURRENT_TIMESTAMP
                """, tenantId, enabled, monthlyBudgetUsd);
    }
}
