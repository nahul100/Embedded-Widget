package com.flyrank.platform;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.flyrank.platform.config.ProductionEnvironmentInitializer;
import com.flyrank.platform.performance.PerformanceEnvironmentInitializer;

@SpringBootApplication
@EnableScheduling
public class WidgetPlatformApplication {

	public static void main(String[] args) {
		SpringApplication application = new SpringApplication(WidgetPlatformApplication.class);
		application.addInitializers(
				new ProductionEnvironmentInitializer(),
				new PerformanceEnvironmentInitializer());
		application.run(args);
	}

}
