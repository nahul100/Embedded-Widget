package com.flyrank.platform.support;

import java.util.Locale;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

public final class TestPostgresDatabaseInitializer
        implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final Pattern DATABASE_PATH =
            Pattern.compile("^jdbc:postgresql://([^/]+)/([^/?;]+)(?:[?;].*)?$");
    private static final Pattern HOST_PORT =
            Pattern.compile("^([^:/\\[\\],@]+)(?::([0-9]{1,5}))?$");
    private static final Pattern IPV6_HOST_PORT =
            Pattern.compile("^\\[([0-9A-Fa-f:.]+)\\](?::([0-9]{1,5}))?$");

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        var environment = context.getEnvironment();
        String datasourceUrl = required(
                environment.getProperty("spring.datasource.url"), "spring.datasource.url");
        String flywayUrl = environment.getProperty("spring.flyway.url");
        if (flywayUrl == null || flywayUrl.isBlank()) {
            flywayUrl = datasourceUrl;
        }
        Set<String> allowedInstances = parseAllowedInstances(required(
                environment.getProperty("app.test.database.allowed-instances"),
                "TEST_DB_ALLOWED_INSTANCES"));
        Set<String> allowedNames = parseAllowedNames(required(
                environment.getProperty("app.test.database.allowed-names"),
                "TEST_DB_ALLOWED_NAMES"));

        DatabaseTarget datasource = parseTarget(datasourceUrl, "spring.datasource.url");
        DatabaseTarget flyway = parseTarget(flywayUrl, "spring.flyway.url");
        String hikariUrl = environment.getProperty("spring.datasource.hikari.jdbc-url");
        DatabaseTarget hikari = null;
        if (hikariUrl != null && !hikariUrl.isBlank()) {
            hikari = parseTarget(hikariUrl.strip(), "spring.datasource.hikari.jdbc-url");
        }
        if (environment.getProperty("spring.datasource.jndi-name") != null
                && !environment.getProperty("spring.datasource.jndi-name").isBlank()) {
            throw new IllegalStateException(
                    "JNDI datasources are not allowed in PostgreSQL integration tests");
        }
        String datasourceType = environment.getProperty("spring.datasource.type");
        if (datasourceType != null && !datasourceType.isBlank()
                && !"com.zaxxer.hikari.HikariDataSource".equals(datasourceType)) {
            throw new IllegalStateException(
                    "Only HikariDataSource is allowed in PostgreSQL integration tests");
        }
        String driverClassName = environment.getProperty("spring.datasource.driver-class-name");
        if (driverClassName != null && !"org.postgresql.Driver".equals(driverClassName)) {
            throw new IllegalStateException(
                    "The PostgreSQL JDBC driver is required for integration tests");
        }
        verifyAllowed(datasource, "spring.datasource.url", allowedInstances, allowedNames);
        verifyAllowed(flyway, "spring.flyway.url", allowedInstances, allowedNames);
        if (hikari != null) {
            verifyAllowed(hikari, "spring.datasource.hikari.jdbc-url", allowedInstances, allowedNames);
            if (!datasource.equals(hikari)) {
                throw new IllegalStateException(
                        "spring.datasource.hikari.jdbc-url must target the same allowlisted test database");
            }
        }
        if (!datasource.equals(flyway)) {
            throw new IllegalStateException(
                    "spring.datasource.url and spring.flyway.url must target the same allowlisted test database");
        }
    }

    private String required(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    name + " must be set to run PostgreSQL integration tests");
        }
        return value.strip();
    }

    private Set<String> parseAllowedInstances(String configured) {
        return Arrays.stream(configured.split(","))
                .map(String::strip)
                .filter(value -> !value.isEmpty())
                .map(this::normalizeAllowlistedInstance)
                .collect(Collectors.toUnmodifiableSet());
    }

    private Set<String> parseAllowedNames(String configured) {
        return Arrays.stream(configured.split(","))
                .map(value -> value.strip().toLowerCase(Locale.ROOT))
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    private String normalizeAllowlistedInstance(String instance) {
        return normalizeAuthority(instance, true);
    }

    private DatabaseTarget parseTarget(String url, String propertyName) {
        Matcher matcher = DATABASE_PATH.matcher(url);
        if (!matcher.matches()) {
            throw new IllegalStateException(
                    propertyName + " must be a PostgreSQL JDBC URL with one explicit database");
        }
        return new DatabaseTarget(
                normalizeAuthority(matcher.group(1), false),
                matcher.group(2).toLowerCase(Locale.ROOT));
    }

    private String normalizeAuthority(String authority, boolean requirePort) {
        Matcher ipv6 = IPV6_HOST_PORT.matcher(authority);
        Matcher host = HOST_PORT.matcher(authority);
        Matcher matcher = ipv6.matches() ? ipv6 : host;
        if (!matcher.matches() || (requirePort && matcher.group(2) == null)) {
            throw new IllegalStateException(
                    "PostgreSQL host/port must be a single allowlisted instance");
        }

        String hostName = matcher.group(1).toLowerCase(Locale.ROOT);
        int port = matcher.group(2) == null ? 5432 : Integer.parseInt(matcher.group(2));
        if (port < 1 || port > 65535) {
            throw new IllegalStateException("PostgreSQL port is outside the valid range");
        }
        return (ipv6.matches() ? "[" + hostName + "]" : hostName) + ":" + port;
    }

    private void verifyAllowed(
            DatabaseTarget target,
            String propertyName,
            Set<String> allowedInstances,
            Set<String> allowedNames) {
        if (!allowedInstances.contains(target.instance()) || !allowedNames.contains(target.database())) {
            throw new IllegalStateException(
                    propertyName + " does not target an explicitly allowlisted test database");
        }
    }

    private record DatabaseTarget(String instance, String database) {
    }
}
