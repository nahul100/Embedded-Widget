package com.flyrank.platform.config;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
class ProductionProfilePropertiesTests {

    @Test
    void productionProfileExplicitlyUsesSafeStartupAndProxyDefaults() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("spring.profiles.active=prod")
                .withUserConfiguration(EmptyConfiguration.class)
                .run(context -> {
                    assertThat(context.getEnvironment().getProperty("spring.jpa.hibernate.ddl-auto"))
                            .isEqualTo("validate");
                    assertThat(context.getEnvironment().getProperty("spring.jpa.open-in-view", Boolean.class))
                            .isFalse();
                    assertThat(context.getEnvironment().getProperty("spring.flyway.enabled", Boolean.class))
                            .isTrue();
                    assertThat(context.getEnvironment().getProperty("server.shutdown"))
                            .isEqualTo("graceful");
                    assertThat(context.getEnvironment().getProperty("server.forward-headers-strategy"))
                            .isEqualTo("NONE");
                    assertThat(context.getEnvironment().getProperty("app.notifications.worker.enabled", Boolean.class))
                            .isTrue();
                    assertThat(context.getEnvironment().getProperty("app.ai.worker.enabled", Boolean.class))
                            .isTrue();
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class EmptyConfiguration {
    }
}
