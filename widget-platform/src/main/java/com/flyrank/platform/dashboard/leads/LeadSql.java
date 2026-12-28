package com.flyrank.platform.dashboard.leads;

import java.time.ZoneOffset;
import java.util.stream.Collectors;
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
                .addValue("search", "%" + escapeLike(filters.search()) + "%")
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
            String payloadMatches = LeadFieldDisplayPolicy.searchablePayloadFields().stream()
                    .map(field -> "s.payload ->> '" + field + "' ILIKE :search ESCAPE E'\\\\'")
                    .collect(Collectors.joining(" OR "));
            where.append(" AND (COALESCE(w.name, '') ILIKE :search ESCAPE E'\\\\'")
                    .append(" OR a.analysis_result ->> 'category' ILIKE :search ESCAPE E'\\\\'")
                    .append(" OR a.analysis_result ->> 'intent' ILIKE :search ESCAPE E'\\\\'")
                    .append(" OR a.analysis_result ->> 'summary' ILIKE :search ESCAPE E'\\\\'")
                    .append(" OR (").append(payloadMatches).append("))");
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

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

}
