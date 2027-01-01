package com.flyrank.platform.performance;

import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("performance")
public class PerformanceSafetyStatus {

    private volatile Report report;

    public void markVerified(
            String databaseName,
            String databaseServerAddress,
            UUID tenantId,
            String tenantSlug,
            UUID widgetPublicId,
            boolean aiEnabled,
            boolean mockAiEnabled) {
        report = new Report(
                "dedicated-test",
                true,
                true,
                true,
                databaseName,
                databaseServerAddress,
                tenantId,
                tenantSlug,
                widgetPublicId,
                aiEnabled,
                mockAiEnabled);
    }

    public Report report() {
        return report;
    }

    public record Report(
            String environment,
            boolean databaseVerified,
            boolean tenantVerified,
            boolean externalProvidersMocked,
            String databaseName,
            String databaseServerAddress,
            UUID tenantId,
            String tenantSlug,
            UUID widgetPublicId,
            boolean aiEnabled,
            boolean mockAiProcessingEnabled) {
    }
}
