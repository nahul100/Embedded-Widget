package com.flyrank.platform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.flyrank.platform.ai.provider.AIProvider;
import com.flyrank.platform.notification.EmailNotificationProvider;
import com.flyrank.platform.notification.WebhookNotificationProvider;
import com.flyrank.platform.support.TestPostgresDatabaseInitializer;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestPostgresDatabaseInitializer.class)
@Tag("integration")
class WidgetPlatformApplicationTests {

	@MockitoBean
	private AIProvider aiProvider;

	@MockitoBean
	private EmailNotificationProvider emailNotificationProvider;

	@MockitoBean
	private WebhookNotificationProvider webhookNotificationProvider;

	@Test
	void contextLoads() {
	}

}
