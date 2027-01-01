package com.flyrank.platform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.health.contributor.HealthContributor;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.health.registry.HealthContributorRegistry;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;

import com.flyrank.platform.ai.provider.AIProvider;
import com.flyrank.platform.notification.EmailNotificationProvider;
import com.flyrank.platform.notification.WebhookNotificationProvider;
import com.flyrank.platform.observability.CorrelationIdFilter;
import com.flyrank.platform.support.TestPostgresDatabaseInitializer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.hamcrest.Matchers.containsString;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestPostgresDatabaseInitializer.class)
@Tag("integration")
class WidgetPlatformApplicationTests {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private HealthContributorRegistry healthContributorRegistry;

	@MockitoBean
	private AIProvider aiProvider;

	@MockitoBean
	private EmailNotificationProvider emailNotificationProvider;

	@MockitoBean
	private WebhookNotificationProvider webhookNotificationProvider;

	@Test
	void contextLoads() {
	}

	@Test
	void livenessAndReadinessAreAvailableWithoutAuthenticationAndHideDetails() throws Exception {
		mockMvc.perform(get("/actuator/health/liveness"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("UP"))
				.andExpect(jsonPath("$.components").doesNotExist());
		mockMvc.perform(get("/actuator/health/readiness"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("UP"))
				.andExpect(jsonPath("$.components").doesNotExist());

		HealthContributor database = healthContributorRegistry.getContributor("db");
		assertThat(database).isInstanceOf(HealthIndicator.class);
		assertThat(((HealthIndicator) database).health().getStatus()).isEqualTo(Status.UP);
	}

	@Test
	void actuatorExposesOnlyHealthAndMetricsAndProtectsMetrics() throws Exception {
		mockMvc.perform(get("/actuator/health"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("UP"))
				.andExpect(jsonPath("$.components").doesNotExist());
		mockMvc.perform(get("/actuator/metrics"))
				.andExpect(status().is3xxRedirection());
		mockMvc.perform(get("/actuator/metrics")
				.with(SecurityMockMvcRequestPostProcessors.user("tenant-user").roles("USER")))
				.andExpect(status().isForbidden());
		mockMvc.perform(get("/actuator/metrics")
				.with(SecurityMockMvcRequestPostProcessors.user("monitor").roles("MONITORING")))
				.andExpect(status().isOk());
		mockMvc.perform(get("/actuator/env"))
				.andExpect(status().is3xxRedirection());
		mockMvc.perform(get("/actuator/beans"))
				.andExpect(status().is3xxRedirection());
	}

	@Test
	void correlationIdIsReturnedForHealthAndAuthenticationResponses() throws Exception {
		mockMvc.perform(get("/actuator/health/liveness")
				.header(CorrelationIdFilter.HEADER_NAME, "validated-trace_42"))
				.andExpect(status().isOk())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
						.header().string(CorrelationIdFilter.HEADER_NAME, "validated-trace_42"));
		mockMvc.perform(get("/dashboard"))
				.andExpect(status().is3xxRedirection())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
						.header().string(CorrelationIdFilter.HEADER_NAME, matchesPattern(
								"[0-9a-fA-F-]{36}")));
	}

	@Test
	void securityHeadersArePresentOnResponses() throws Exception {
		mockMvc.perform(get("/actuator/health/liveness"))
				.andExpect(status().isOk())
				.andExpect(header().string("X-Content-Type-Options", "nosniff"))
				.andExpect(header().string("X-Frame-Options", "DENY"))
				.andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
				.andExpect(header().string("Permissions-Policy", "camera=(), microphone=(), geolocation=()"))
				.andExpect(header().string("Content-Security-Policy",
						containsString("style-src 'self' 'unsafe-inline'")));
	}

	@Test
	void corsIsLimitedToPublicWidgetRoutesWithoutCredentials() throws Exception {
		mockMvc.perform(options("/public/v1/widgets/{id}/config", java.util.UUID.randomUUID())
				.header("Origin", "https://customer.example")
				.header("Access-Control-Request-Method", "GET"))
				.andExpect(status().isOk())
				.andExpect(header().string("Access-Control-Allow-Origin", "https://customer.example"))
				.andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));

		mockMvc.perform(options("/api/owner/widgets")
				.header("Origin", "https://attacker.example")
				.header("Access-Control-Request-Method", "POST"))
				.andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
	}

}
