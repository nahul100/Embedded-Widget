package com.flyrank.platform.performance;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("performance")
public class PerformanceDatabaseIdentityVerifier {

    private static final String DATABASE_MARKER = "flyrank-performance-v1";

    private final JdbcTemplate jdbcTemplate;
    private final String allowedDatabase;
    private final Set<String> allowedServerAddresses;

    public PerformanceDatabaseIdentityVerifier(
            JdbcTemplate jdbcTemplate,
            @Value("${app.performance.database.allowed-name}") String allowedDatabase,
            @Value("${app.performance.database.allowed-server-addresses}") String allowedServerAddresses) {
        this.jdbcTemplate = jdbcTemplate;
        this.allowedDatabase = allowedDatabase.toLowerCase(Locale.ROOT);
        this.allowedServerAddresses = Arrays.stream(allowedServerAddresses.split(","))
                .map(value -> value.strip().toLowerCase(Locale.ROOT))
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    public DatabaseIdentity verify() {
        DatabaseIdentity database = jdbcTemplate.queryForObject("""
                SELECT current_database(),
                       inet_server_addr()::text,
                       shobj_description(database_info.oid, 'pg_database')
                FROM pg_database database_info
                WHERE database_info.datname = current_database()
                """,
                (resultSet, rowNumber) -> new DatabaseIdentity(
                        resultSet.getString(1),
                        resultSet.getString(2),
                        resultSet.getString(3)));
        if (database == null
                || !allowedDatabase.equalsIgnoreCase(database.name())
                || database.serverAddress() == null
                || !allowedServerAddresses.contains(database.serverAddress().toLowerCase(Locale.ROOT))
                || !DATABASE_MARKER.equals(database.comment())) {
            throw new IllegalStateException(
                    "Connected PostgreSQL database identity does not match the provisioned performance database");
        }
        return database;
    }

    public record DatabaseIdentity(String name, String serverAddress, String comment) {
    }
}
