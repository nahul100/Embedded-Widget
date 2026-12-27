package com.flyrank.platform.dashboard.leads;

import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

final class LeadSql {

    private LeadSql() {
    }

    static MapSqlParameterSource parameters(UUID tenantId, LeadFilters filters) {
        return new MapSqlParameterSource()
                .addValue("tenantId", tenantId)
                .addValue("fromInclusive", filters.fromDate().atStartOfDay().atOffset(ZoneOffset.UTC))
                .addValue("toExclusive", filters.toDate().plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC))
                .addValue("search", "%" + filters.search() + "%")
                .addValue("widgetId", filters.widgetId())
                .addValue("submissionStatus", filters.submissionStatus())
                .addValue("category", filters.category())
                .addValue("priority", filters.priority())
                .addValue("analysisStatus", filters.analysisStatus());
    }

    static String where(LeadFilters filters) {
        StringBuilder where = new StringBuilder("""
                s.tenant_id = :tenantId
                AND s.submitted_at >= :fromInclusive
                AND s.submitted_at < :toExclusive
                """);
        if (!filters.search().isEmpty()) {
            where.append("""
                    AND (s.payload::text ILIKE :search
                         OR COALESCE(w.name, '') ILIKE :search)
                    """);
        }
        if (filters.widgetId() != null) {
            where.append(" AND s.widget_id = :widgetId");
        }
        if (!filters.submissionStatus().isEmpty()) {
            where.append(" AND s.status = :submissionStatus");
        }
        if (!filters.category().isEmpty()) {
            where.append(" AND a.analysis_result ->> 'category' ILIKE :category");
        }
        if (!filters.priority().isEmpty()) {
            where.append(" AND a.analysis_result ->> 'priority' = :priority");
        }
        if (!filters.analysisStatus().isEmpty()) {
            if (filters.analysisStatus().equals("NOT_QUEUED")) {
                where.append(" AND a.id IS NULL");
            } else {
                where.append(" AND a.status = :analysisStatus");
            }
        }
        return where.toString();
    }

}
