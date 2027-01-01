package com.flyrank.platform.performance;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;

import com.flyrank.platform.ai.provider.AIProvider;
import com.flyrank.platform.ai.provider.AIProviderException;
import com.flyrank.platform.ai.provider.AIResponse;
import com.flyrank.platform.notification.EmailNotificationProvider;
import com.flyrank.platform.notification.WebhookNotificationProvider;

import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@Profile("performance")
public class PerformanceProviderConfiguration {

    @Bean
    @Primary
    EmailNotificationProvider performanceEmailSink() {
        return (recipients, subject, body) -> {
        };
    }

    @Bean
    @Primary
    WebhookNotificationProvider performanceWebhookSink() {
        return (endpoint, eventId, jsonBody) -> {
        };
    }

    @Bean
    @Primary
    AIProvider performanceAiProvider(
            ObjectMapper objectMapper,
            @Value("${app.performance.ai.mock-processing-enabled:false}") boolean mockAiEnabled) {
        return new AIProvider() {
            @Override
            public String providerName() {
                return "performance-mock";
            }

            @Override
            public String modelName() {
                return "performance-mock";
            }

            @Override
            public AIResponse analyze(com.flyrank.platform.ai.provider.AIRequest request) {
                if (!mockAiEnabled) {
                    throw new AIProviderException("AI mock processing is disabled in the performance profile");
                }
                var result = objectMapper.createObjectNode();
                result.put("category", "performance-test");
                result.put("intent", "performance-test");
                result.put("summary", "Synthetic performance analysis");
                result.put("priority", "LOW");
                return new AIResponse(result, 0, 0);
            }
        };
    }
}
