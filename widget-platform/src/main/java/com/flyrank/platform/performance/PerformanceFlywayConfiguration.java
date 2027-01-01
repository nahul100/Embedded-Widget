package com.flyrank.platform.performance;

import org.flywaydb.core.Flyway;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("performance")
public class PerformanceFlywayConfiguration {

    @Bean
    FlywayMigrationStrategy performanceFlywayMigrationStrategy(
            PerformanceDatabaseIdentityVerifier databaseIdentityVerifier) {
        return (Flyway flyway) -> {
            databaseIdentityVerifier.verify();
            flyway.migrate();
        };
    }
}
