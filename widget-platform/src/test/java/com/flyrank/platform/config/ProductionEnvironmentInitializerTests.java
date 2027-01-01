package com.flyrank.platform.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
class ProductionEnvironmentInitializerTests {

    private final ProductionEnvironmentInitializer initializer = new ProductionEnvironmentInitializer();

    @Test
    void productionStartupRequiresEveryExternalCredentialWithoutEchoingValues() {
        MockEnvironment environment = productionEnvironment();
        environment.setProperty("SMTP_PASSWORD", " ");

        try (GenericApplicationContext context = contextWith(environment)) {
            assertThatThrownBy(() -> initializer.initialize(context))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("SMTP_PASSWORD")
                    .hasMessageNotContaining("db-secret")
                    .hasMessageNotContaining("smtp-secret")
                    .hasMessageNotContaining("ai-secret");
        }
    }

    @Test
    void nonProductionProfilesDoNotRequireProductionSecrets() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("test");
        try (GenericApplicationContext context = contextWith(environment)) {
            assertThatCode(() -> initializer.initialize(context)).doesNotThrowAnyException();
        }
    }

    @Test
    void completeProductionConfigurationPassesValidation() {
        MockEnvironment environment = productionEnvironment();
        try (GenericApplicationContext context = contextWith(environment)) {
            assertThatCode(() -> initializer.initialize(context)).doesNotThrowAnyException();
        }
    }

    private MockEnvironment productionEnvironment() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        environment.setProperty("DB_HOST", "db.internal");
        environment.setProperty("DB_NAME", "platform");
        environment.setProperty("DB_USERNAME", "platform_user");
        environment.setProperty("DB_PASSWORD", "db-secret");
        environment.setProperty("SMTP_HOST", "smtp.internal");
        environment.setProperty("SMTP_USERNAME", "smtp-user");
        environment.setProperty("SMTP_PASSWORD", "smtp-secret");
        environment.setProperty("NOTIFICATION_FROM", "notifications@example.test");
        environment.setProperty("OPENAI_API_KEY", "ai-secret");
        return environment;
    }

    private GenericApplicationContext contextWith(MockEnvironment environment) {
        GenericApplicationContext context = new GenericApplicationContext();
        context.setEnvironment(environment);
        return context;
    }
}
