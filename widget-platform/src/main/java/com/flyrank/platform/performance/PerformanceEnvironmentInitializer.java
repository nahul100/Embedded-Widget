package com.flyrank.platform.performance;

import java.util.Locale;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Profiles;

public final class PerformanceEnvironmentInitializer
        implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final Pattern JDBC_URL =
            Pattern.compile("^jdbc:postgresql://(\\[[0-9A-Fa-f:.]+\\]|[^/:?@]+):([0-9]{1,5})/([^/?;]+)(?:[?;].*)?$");
    private static final Pattern INSTANCE =
            Pattern.compile("^(\\[[0-9A-Fa-f:.]+\\]|[^/:?@]+):([0-9]{1,5})$");
    private static final Pattern SERVER_ADDRESS = Pattern.compile("^[0-9A-Fa-f:.]+$");
    private static final Pattern PERF_TENANT_SLUG =
            Pattern.compile("^perf-[a-z0-9][a-z0-9-]{0,94}$");
    private static final Pattern PERF_DATABASE_NAME =
            Pattern.compile("^(?:perf|performance|widget_perf)(?:[-_][a-z0-9]+)*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern PERF_DATABASE_USER =
            Pattern.compile("^(?:perf|performance|widget_perf)(?:[-_][a-z0-9]+)*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern PRODUCTION_HOST =
            Pattern.compile("(^|[.-])(prod|production|live)([.-]|$)", Pattern.CASE_INSENSITIVE);

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        var environment = context.getEnvironment();
        if (!environment.acceptsProfiles(Profiles.of("performance"))) {
            return;
        }

        requireEquals(environment.getProperty("PERF_ENVIRONMENT"), "dedicated-test", "PERF_ENVIRONMENT");

        String allowedInstance = normalizeInstance(required(
                environment.getProperty("app.performance.database.allowed-instance"),
                "PERF_DB_ALLOWED_INSTANCE"));
        String allowedName = required(
                environment.getProperty("app.performance.database.allowed-name"),
                "PERF_DB_ALLOWED_NAME").toLowerCase(Locale.ROOT);
        if (!PERF_DATABASE_NAME.matcher(allowedName).matches()) {
            throw new IllegalStateException("PERF_DB_ALLOWED_NAME must identify a dedicated performance database");
        }
        String allowedUser = required(
                environment.getProperty("app.performance.database.allowed-user"),
                "PERF_DB_ALLOWED_USER");
        if (!PERF_DATABASE_USER.matcher(allowedUser).matches()) {
            throw new IllegalStateException("PERF_DB_ALLOWED_USER must identify a dedicated performance database role");
        }

        DatabaseTarget datasource = parseUrl(
                required(environment.getProperty("spring.datasource.url"), "spring.datasource.url"),
                "spring.datasource.url");
        String hikariUrl = environment.getProperty("spring.datasource.hikari.jdbc-url");
        if (hikariUrl != null && !hikariUrl.isBlank()) {
            DatabaseTarget hikari = parseUrl(hikariUrl.strip(), "spring.datasource.hikari.jdbc-url");
            verifyTarget(hikari, allowedInstance, allowedName, "spring.datasource.hikari.jdbc-url");
            if (!datasource.equals(hikari)) {
                throw new IllegalStateException(
                        "spring.datasource.hikari.jdbc-url must target the approved datasource database");
            }
        }
        String configuredFlywayUrl = environment.getProperty("spring.flyway.url");
        DatabaseTarget flyway = parseUrl(
                configuredFlywayUrl == null || configuredFlywayUrl.isBlank()
                        ? required(environment.getProperty("spring.datasource.url"), "spring.datasource.url")
                        : configuredFlywayUrl.strip(),
                "spring.flyway.url");
        verifyTarget(datasource, allowedInstance, allowedName, "spring.datasource.url");
        verifyTarget(flyway, allowedInstance, allowedName, "spring.flyway.url");
        if (!datasource.equals(flyway)) {
            throw new IllegalStateException(
                    "spring.datasource.url and spring.flyway.url must target the same approved performance database");
        }

        if (environment.getProperty("spring.datasource.jndi-name") != null
                && !environment.getProperty("spring.datasource.jndi-name").isBlank()) {
            throw new IllegalStateException("JNDI datasources are not supported by the performance profile");
        }
        String datasourceType = environment.getProperty("spring.datasource.type");
        if (datasourceType != null && !datasourceType.isBlank()
                && !"com.zaxxer.hikari.HikariDataSource".equals(datasourceType)) {
            throw new IllegalStateException("Only the approved PostgreSQL Hikari datasource is supported");
        }
        String hikariDataSourceClass = environment.getProperty("spring.datasource.hikari.data-source-class-name");
        if (hikariDataSourceClass != null && !hikariDataSourceClass.isBlank()) {
            throw new IllegalStateException("Hikari dataSourceClassName overrides are not supported by the performance profile");
        }
        if (!"org.postgresql.Driver".equals(environment.getProperty("spring.datasource.driver-class-name"))) {
            throw new IllegalStateException("The performance profile requires the PostgreSQL JDBC driver");
        }
        String datasourceUser = required(environment.getProperty("spring.datasource.username"), "PERF_DB_USERNAME");
        if (!allowedUser.equals(datasourceUser)) {
            throw new IllegalStateException("Datasource username does not match PERF_DB_ALLOWED_USER");
        }
        required(environment.getProperty("spring.datasource.password"), "PERF_DB_PASSWORD");
        String hikariUser = environment.getProperty("spring.datasource.hikari.username");
        if (hikariUser != null && !hikariUser.isBlank() && !hikariUser.equals(datasourceUser)) {
            throw new IllegalStateException("Hikari and datasource must use the approved performance database user");
        }
        String hikariPassword = environment.getProperty("spring.datasource.hikari.password");
        if (hikariPassword != null && !hikariPassword.equals(environment.getProperty("spring.datasource.password"))) {
            throw new IllegalStateException("Hikari and datasource must use the same performance database password");
        }
        String flywayUser = environment.getProperty("spring.flyway.user");
        if (flywayUser != null && !flywayUser.isBlank() && !flywayUser.equals(datasourceUser)) {
            throw new IllegalStateException("Flyway and datasource must use the same performance database user");
        }
        String datasourcePassword = environment.getProperty("spring.datasource.password");
        String flywayPassword = environment.getProperty("spring.flyway.password");
        if (flywayPassword != null && !flywayPassword.equals(datasourcePassword)) {
            throw new IllegalStateException("Flyway and datasource must use the same performance database password");
        }
        if (!environment.getProperty("spring.flyway.enabled", Boolean.class, true)) {
            throw new IllegalStateException("Flyway must be enabled for the performance database");
        }

        requireUuid(environment.getProperty("app.performance.tenant.id"), "PERF_TEST_TENANT_ID");
        String tenantSlug = required(
                environment.getProperty("app.performance.tenant.slug"), "PERF_TEST_TENANT_SLUG");
        if (!PERF_TENANT_SLUG.matcher(tenantSlug).matches()) {
            throw new IllegalStateException("PERF_TEST_TENANT_SLUG must start with perf- and contain only safe slug characters");
        }
        requireUuid(environment.getProperty("app.performance.widget.public-id"), "WIDGET_PUBLIC_ID");
        parseServerAddresses(required(
                environment.getProperty("app.performance.database.allowed-server-addresses"),
                "PERF_DB_ALLOWED_SERVER_ADDRESSES"));

        String mockAi = environment.getProperty("app.performance.ai.mock-processing-enabled", "false");
        if (!"true".equalsIgnoreCase(mockAi) && !"false".equalsIgnoreCase(mockAi)) {
            throw new IllegalStateException("PERF_MOCK_AI_ENABLED must be true or false");
        }
    }

    private DatabaseTarget parseUrl(String url, String propertyName) {
        Matcher matcher = JDBC_URL.matcher(url);
        if (!matcher.matches()) {
            throw new IllegalStateException(
                    propertyName + " must be a single-host PostgreSQL JDBC URL with an explicit port and database");
        }
        String instance = normalizeInstance(matcher.group(1) + ":" + matcher.group(2));
        return new DatabaseTarget(instance, matcher.group(3).toLowerCase(Locale.ROOT));
    }

    private String normalizeInstance(String instance) {
        Matcher matcher = INSTANCE.matcher(instance.strip());
        if (!matcher.matches()) {
            throw new IllegalStateException("PERF_DB_ALLOWED_INSTANCE must be one explicit host:port");
        }
        int port = Integer.parseInt(matcher.group(2));
        if (port < 1 || port > 65535) {
            throw new IllegalStateException("Performance database port must be between 1 and 65535");
        }
        String host = matcher.group(1).toLowerCase(Locale.ROOT);
        if (PRODUCTION_HOST.matcher(host).find()) {
            throw new IllegalStateException("Production-like database hosts are forbidden");
        }
        return host + ":" + port;
    }

    private void verifyTarget(
            DatabaseTarget target,
            String allowedInstance,
            String allowedName,
            String propertyName) {
        if (!target.instance().equals(allowedInstance) || !target.database().equals(allowedName)) {
            throw new IllegalStateException(
                    propertyName + " does not target the explicitly approved performance database");
        }
    }

    private Set<String> parseServerAddresses(String addresses) {
        Set<String> parsed = Arrays.stream(addresses.split(","))
                .map(String::strip)
                .filter(value -> !value.isEmpty())
                .peek(value -> {
                    if (!isNumericServerAddress(value)) {
                        throw new IllegalStateException(
                                "PERF_DB_ALLOWED_SERVER_ADDRESSES must contain numeric IPv4 or IPv6 addresses");
                    }
                })
                .map(value -> value.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        if (parsed.isEmpty()) {
            throw new IllegalStateException("PERF_DB_ALLOWED_SERVER_ADDRESSES must not be empty");
        }
        return parsed;
    }

    private boolean isNumericServerAddress(String value) {
        if (!SERVER_ADDRESS.matcher(value).matches()) {
            return false;
        }
        if (value.contains(":")) {
            return true;
        }
        String[] octets = value.split("\\.", -1);
        if (octets.length != 4) {
            return false;
        }
        return Arrays.stream(octets).allMatch(octet -> {
            try {
                int number = Integer.parseInt(octet);
                return number >= 0 && number <= 255;
            } catch (NumberFormatException exception) {
                return false;
            }
        });
    }

    private UUID requireUuid(String value, String propertyName) {
        try {
            return UUID.fromString(required(value, propertyName));
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(propertyName + " must be a UUID");
        }
    }

    private String required(String value, String propertyName) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(propertyName + " is required for the performance profile");
        }
        return value.strip();
    }

    private void requireEquals(String value, String expected, String propertyName) {
        if (!expected.equals(value)) {
            throw new IllegalStateException(propertyName + " must be " + expected);
        }
    }

    private record DatabaseTarget(String instance, String database) {
    }
}
