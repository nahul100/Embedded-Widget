package com.flyrank.platform.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.SQLException;

import javax.sql.DataSource;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.jdbc.health.DataSourceHealthIndicator;

@Tag("unit")
class HealthBehaviorTests {

    @Test
    void databaseHealthIsDownWhenPostgresCannotBeReached() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenThrow(new SQLException("database unavailable"));

        var indicator = new DataSourceHealthIndicator(dataSource);
        var health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
    }

}
