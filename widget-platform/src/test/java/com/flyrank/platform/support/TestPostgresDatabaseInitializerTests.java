package com.flyrank.platform.support;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

@Tag("unit")
class TestPostgresDatabaseInitializerTests {

    private static final String TEST_URL =
            "jdbc:postgresql://test-db.local:5432/widget_platform_test";

    private final TestPostgresDatabaseInitializer initializer = new TestPostgresDatabaseInitializer();

    @Test
    void acceptsMatchingAllowlistedDatasourceAndFlywayTargets() {
        GenericApplicationContext context = contextWithProperties();

        assertThatCode(() -> initializer.initialize(context)).doesNotThrowAnyException();
    }

    @Test
    void rejectsDatasourceUrlOverriddenBySpringEnvironment() {
        GenericApplicationContext context = contextWithProperties();
        context.getEnvironment().getPropertySources().addFirst(
                new SystemEnvironmentPropertySource("test-system-environment", Map.of(
                        "SPRING_DATASOURCE_URL",
                        "jdbc:postgresql://production-db.local:5432/widget_platform")));

        assertThatThrownBy(() -> initializer.initialize(context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("spring.datasource.url");
    }

    @Test
    void rejectsFlywayUrlOverriddenBySpringEnvironment() {
        GenericApplicationContext context = contextWithProperties();
        context.getEnvironment().getPropertySources().addFirst(
                new SystemEnvironmentPropertySource("test-system-environment", Map.of(
                        "SPRING_FLYWAY_URL",
                        "jdbc:postgresql://production-db.local:5432/widget_platform")));

        assertThatThrownBy(() -> initializer.initialize(context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("spring.flyway.url");
    }

    @Test
    void rejectsDatasourceAndFlywayTargetsThatDifferEvenWhenBothAreAllowlisted() {
        GenericApplicationContext context = contextWithProperties();
        context.getEnvironment().getPropertySources().addFirst(
                new org.springframework.core.env.MapPropertySource(
                        "flyway-test-override",
                        Map.of("spring.flyway.url",
                                "jdbc:postgresql://test-db.local:5432/other_test")));
        context.getEnvironment().getPropertySources().addFirst(
                new org.springframework.core.env.MapPropertySource(
                        "database-name-allowlist",
                        Map.of("app.test.database.allowed-names",
                                "widget_platform_test,other_test")));

        assertThatThrownBy(() -> initializer.initialize(context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must target the same");
    }

    @Test
    void rejectsHikariJdbcUrlOutsideTheAllowlist() {
        GenericApplicationContext context = contextWithProperties();
        context.getEnvironment().getPropertySources().addFirst(
                new SystemEnvironmentPropertySource("test-system-environment", Map.of(
                        "SPRING_DATASOURCE_HIKARI_JDBC_URL",
                        "jdbc:postgresql://production-db.local:5432/widget_platform")));

        assertThatThrownBy(() -> initializer.initialize(context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("spring.datasource.hikari.jdbc-url");
    }

    @Test
    void rejectsJndiDatasourceOverride() {
        GenericApplicationContext context = contextWithProperties();
        context.getEnvironment().getPropertySources().addFirst(
                new SystemEnvironmentPropertySource("test-system-environment", Map.of(
                        "SPRING_DATASOURCE_JNDI_NAME",
                        "java:comp/env/jdbc/production")));

        assertThatThrownBy(() -> initializer.initialize(context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JNDI");
    }

    private GenericApplicationContext contextWithProperties() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("spring.datasource.url", TEST_URL)
                .withProperty("spring.flyway.url", TEST_URL)
                .withProperty("app.test.database.allowed-instances", "test-db.local:5432")
                .withProperty("app.test.database.allowed-names", "widget_platform_test");
        GenericApplicationContext context = new GenericApplicationContext();
        context.setEnvironment(environment);
        return context;
    }
}
