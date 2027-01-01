package com.flyrank.platform.performance;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("performance")
public class PerformanceSafetyVerifier implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;
    private final PerformanceDatabaseIdentityVerifier databaseIdentityVerifier;
    private final PerformanceSafetyStatus safetyStatus;
    private final UUID tenantId;
    private final String tenantSlug;
    private final UUID widgetPublicId;
    private final boolean mockAiEnabled;

    public PerformanceSafetyVerifier(
            JdbcTemplate jdbcTemplate,
            PerformanceDatabaseIdentityVerifier databaseIdentityVerifier,
            PerformanceSafetyStatus safetyStatus,
            @Value("${app.performance.tenant.id}") UUID tenantId,
            @Value("${app.performance.tenant.slug}") String tenantSlug,
            @Value("${app.performance.widget.public-id}") UUID widgetPublicId,
            @Value("${app.performance.ai.mock-processing-enabled:false}") boolean mockAiEnabled) {
        this.jdbcTemplate = jdbcTemplate;
        this.databaseIdentityVerifier = databaseIdentityVerifier;
        this.safetyStatus = safetyStatus;
        this.tenantId = tenantId;
        this.tenantSlug = tenantSlug;
        this.widgetPublicId = widgetPublicId;
        this.mockAiEnabled = mockAiEnabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        PerformanceDatabaseIdentityVerifier.DatabaseIdentity database = databaseIdentityVerifier.verify();

        TenantIdentity tenant = jdbcTemplate.query("""
                SELECT t.slug, COALESCE(settings.enabled, FALSE) AS ai_enabled
                FROM tenants t
                JOIN widgets w ON w.tenant_id = t.id
                LEFT JOIN tenant_ai_settings settings ON settings.tenant_id = t.id
                WHERE t.id = ?
                  AND t.slug = ?
                  AND w.public_id = ?
                  AND w.status = 'active'
                """,
                resultSet -> resultSet.next()
                        ? new TenantIdentity(resultSet.getString("slug"), resultSet.getBoolean("ai_enabled"))
                        : null,
                tenantId,
                tenantSlug,
                widgetPublicId);
        if (tenant == null || !tenantSlug.equals(tenant.slug())) {
            throw new IllegalStateException(
                    "Configured performance tenant and active widget were not found in the approved database");
        }
        if (tenant.aiEnabled() && !mockAiEnabled) {
            throw new IllegalStateException(
                    "AI is enabled for the performance tenant; disable it or explicitly enable mocked AI processing");
        }

        safetyStatus.markVerified(
                database.name(),
                database.serverAddress(),
                tenantId,
                tenant.slug(),
                widgetPublicId,
                tenant.aiEnabled(),
                mockAiEnabled);
    }

    private record TenantIdentity(String slug, boolean aiEnabled) {
    }
}
