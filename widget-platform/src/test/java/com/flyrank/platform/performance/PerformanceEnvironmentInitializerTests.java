package com.flyrank.platform.performance;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

@Tag("unit")
class PerformanceEnvironmentInitializerTests {

    private static final String SAFE_URL =
            "jdbc:postgresql://pg.perf.test:5432/widget_perf?currentSchema=public";

    @Test
    void acceptsOnlyTheExplicitlyApprovedDatasourceAndFlywayTarget() {
        GenericApplicationContext context = contextWithPerformanceProperties();

        assertThatNoException()
                .isThrownBy(() -> new PerformanceEnvironmentInitializer().initialize(context));
    }

    @Test
    void rejectsDatasourceEnvironmentOverrideOutsideTheAllowlist() {
        GenericApplicationContext context = contextWithPerformanceProperties();
        context.getEnvironment().getPropertySources().addFirst(new SystemEnvironmentPropertySource(
                "test-environment",
                Map.of("SPRING_DATASOURCE_URL", "jdbc:postgresql://prod-db.example:5432/widget_perf")));

        assertThatThrownBy(() -> new PerformanceEnvironmentInitializer().initialize(context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Production-like database hosts are forbidden");
    }

    @Test
    void rejectsFlywayEnvironmentOverrideOutsideTheAllowlist() {
        GenericApplicationContext context = contextWithPerformanceProperties();
        context.getEnvironment().getPropertySources().addFirst(new SystemEnvironmentPropertySource(
                "test-environment",
                Map.of("SPRING_FLYWAY_URL", "jdbc:postgresql://pg.perf.test:5432/production")));

        assertThatThrownBy(() -> new PerformanceEnvironmentInitializer().initialize(context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("spring.flyway.url");
    }

    @Test
    void rejectsFlywayTargetThatDiffersFromDatasource() {
        GenericApplicationContext context = contextWithPerformanceProperties();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource(
                "flyway-override",
                Map.of("spring.flyway.url", "jdbc:postgresql://other.perf.test:5432/widget_perf")));

        assertThatThrownBy(() -> new PerformanceEnvironmentInitializer().initialize(context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("spring.flyway.url");
    }

    @Test
    void rejectsHikariJdbcUrlOverrideOutsideTheAllowlist() {
        GenericApplicationContext context = contextWithPerformanceProperties();
        context.getEnvironment().getPropertySources().addFirst(new SystemEnvironmentPropertySource(
                "test-environment",
                Map.of("SPRING_DATASOURCE_HIKARI_JDBC_URL", "jdbc:postgresql://prod-db.example:5432/widget_perf")));

        assertThatThrownBy(() -> new PerformanceEnvironmentInitializer().initialize(context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Production-like database hosts are forbidden");
    }

    @Test
    void rejectsJndiDatasourceOverride() {
        GenericApplicationContext context = contextWithPerformanceProperties();
        context.getEnvironment().getPropertySources().addFirst(new SystemEnvironmentPropertySource(
                "test-environment",
                Map.of("SPRING_DATASOURCE_JNDI_NAME", "java:comp/env/jdbc/production")));

        assertThatThrownBy(() -> new PerformanceEnvironmentInitializer().initialize(context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JNDI");
    }

    @Test
    void rejectsDatabaseNameWithoutPerformanceMarker() {
        GenericApplicationContext context = contextWithPerformanceProperties();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource(
                "database-name-override",
                Map.of(
                        "app.performance.database.allowed-name", "production",
                        "spring.datasource.url", "jdbc:postgresql://pg.perf.test:5432/production",
                        "spring.flyway.url", "jdbc:postgresql://pg.perf.test:5432/production")));

        assertThatThrownBy(() -> new PerformanceEnvironmentInitializer().initialize(context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PERF_DB_ALLOWED_NAME");
    }

    private GenericApplicationContext contextWithPerformanceProperties() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("performance");
        Map<String, Object> properties = new HashMap<>();
        properties.put("PERF_ENVIRONMENT", "dedicated-test");
        properties.put("app.performance.database.allowed-instance", "pg.perf.test:5432");
        properties.put("app.performance.database.allowed-name", "widget_perf");
        properties.put("app.performance.database.allowed-user", "performance_user");
        properties.put("app.performance.database.allowed-server-addresses", "10.4.0.8");
        properties.put("app.performance.tenant.id", "00000000-0000-4000-8000-000000000001");
        properties.put("app.performance.tenant.slug", "perf-smoke");
        properties.put("app.performance.widget.public-id", "00000000-0000-4000-8000-000000000002");
        properties.put("spring.datasource.url", SAFE_URL);
        properties.put("spring.flyway.url", SAFE_URL);
        properties.put("spring.datasource.username", "performance_user");
        properties.put("spring.datasource.password", "performance_password");
        properties.put("spring.datasource.driver-class-name", "org.postgresql.Driver");
        properties.put("spring.flyway.user", "performance_user");
        properties.put("spring.flyway.password", "performance_password");
        properties.put("spring.flyway.enabled", "true");
        environment.getPropertySources().addFirst(new MapPropertySource("performance-test", properties));

        GenericApplicationContext context = new GenericApplicationContext();
        context.setEnvironment(environment);
        return context;
    }
}
