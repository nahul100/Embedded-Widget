package com.flyrank.platform.config;

import java.util.ArrayList;
import java.util.List;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Profiles;

public final class ProductionEnvironmentInitializer
        implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final List<String> REQUIRED_PROPERTIES = List.of(
            "DB_HOST",
            "DB_NAME",
            "DB_USERNAME",
            "DB_PASSWORD",
            "SMTP_HOST",
            "SMTP_USERNAME",
            "SMTP_PASSWORD",
            "NOTIFICATION_FROM",
            "OPENAI_API_KEY");

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        var environment = context.getEnvironment();
        if (!environment.acceptsProfiles(Profiles.of("prod"))) {
            return;
        }

        List<String> missing = new ArrayList<>();
        for (String property : REQUIRED_PROPERTIES) {
            String value = environment.getProperty(property);
            if (value == null || value.isBlank()) {
                missing.add(property);
            }
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException(
                    "Missing required production configuration: " + String.join(", ", missing));
        }
    }
}
