package com.flyrank.platform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import com.flyrank.platform.support.TestPostgresDatabaseInitializer;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestPostgresDatabaseInitializer.class)
@Tag("integration")
class WidgetPlatformApplicationTests {

	@Test
	void contextLoads() {
	}

}
