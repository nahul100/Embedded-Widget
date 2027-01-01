package com.flyrank.platform.config;

import com.flyrank.platform.ai.analysis.LeadAnalysisClaimService;
import com.flyrank.platform.ai.analysis.LeadAnalysisProcessor;
import com.flyrank.platform.ai.analysis.LeadAnalysisWorker;
import com.flyrank.platform.notification.NotificationDeliveryService;
import com.flyrank.platform.notification.NotificationOutboxClaimService;
import com.flyrank.platform.notification.NotificationOutboxStatusService;
import com.flyrank.platform.notification.NotificationOutboxWorker;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@Tag("unit")
class BackgroundWorkerRecoveryModeTests {

    @Test
    void notificationWorkerRemainsEnabledByDefaultAndCanBeDisabledForRecovery() {
        notificationContext().run(context ->
                assertThat(context).hasSingleBean(NotificationOutboxWorker.class));

        notificationContext("app.notifications.worker.enabled=false").run(context ->
                assertThat(context).doesNotHaveBean(NotificationOutboxWorker.class));
    }

    @Test
    void aiWorkerRemainsEnabledByDefaultAndCanBeDisabledForRecovery() {
        aiContext().run(context ->
                assertThat(context).hasSingleBean(LeadAnalysisWorker.class));

        aiContext("app.ai.worker.enabled=false").run(context ->
                assertThat(context).doesNotHaveBean(LeadAnalysisWorker.class));
    }

    private ApplicationContextRunner notificationContext(String... properties) {
        return new ApplicationContextRunner()
                .withUserConfiguration(NotificationWorkerConfiguration.class)
                .withBean(NotificationOutboxClaimService.class, () -> mock(NotificationOutboxClaimService.class))
                .withBean(NotificationDeliveryService.class, () -> mock(NotificationDeliveryService.class))
                .withBean(NotificationOutboxStatusService.class, () -> mock(NotificationOutboxStatusService.class))
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .withPropertyValues(properties);
    }

    private ApplicationContextRunner aiContext(String... properties) {
        return new ApplicationContextRunner()
                .withUserConfiguration(AiWorkerConfiguration.class)
                .withBean(LeadAnalysisClaimService.class, () -> mock(LeadAnalysisClaimService.class))
                .withBean(LeadAnalysisProcessor.class, () -> mock(LeadAnalysisProcessor.class))
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .withPropertyValues(properties);
    }

    @Configuration(proxyBeanMethods = false)
    @Import(NotificationOutboxWorker.class)
    static class NotificationWorkerConfiguration {
    }

    @Configuration(proxyBeanMethods = false)
    @Import(LeadAnalysisWorker.class)
    static class AiWorkerConfiguration {
    }
}
