package com.flyrank.platform;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class WidgetPlatformApplication {

	public static void main(String[] args) {
		SpringApplication.run(WidgetPlatformApplication.class, args);
	}

}
