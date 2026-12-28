package com.flyrank.platform.support;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

public final class TestPostgresDatabaseInitializer
        implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final Pattern DATABASE_PATH =
            Pattern.compile("^jdbc:postgresql://[^/]+/([^?;]+)(?:[?;].*)?$");

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        String url = required("TEST_DB_URL");
        required("TEST_DB_USERNAME");
        required("TEST_DB_PASSWORD");

        Matcher matcher = DATABASE_PATH.matcher(url);
        if (!matcher.matches()) {
            throw new IllegalStateException(
                    "TEST_DB_URL must be a PostgreSQL JDBC URL with an explicit database name");
        }

        String testDatabase = matcher.group(1).toLowerCase(Locale.ROOT);
        String developmentDatabase = System.getenv("DB_NAME");
        if (!testDatabase.endsWith("_test")
                || testDatabase.equals("widget_platform")
                || (developmentDatabase != null
                        && testDatabase.equals(developmentDatabase.toLowerCase(Locale.ROOT)))) {
            throw new IllegalStateException(
                    "Integration tests require a dedicated PostgreSQL database whose name ends with _test");
        }
    }

    private String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    name + " must be set to run PostgreSQL integration tests");
        }
        return value;
    }
}
