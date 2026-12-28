package com.flyrank.platform.dashboard.leads;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.servlet.http.HttpSession;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.tenant.service.TenantManagerAccessService;

@Service
public class LeadAnalyticsService {

    private final TenantManagerAccessService accessService;
    private final NamedParameterJdbcTemplate jdbcTemplate;

    public LeadAnalyticsService(
            TenantManagerAccessService accessService,
            NamedParameterJdbcTemplate jdbcTemplate) {
        this.accessService = accessService;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public LeadAnalytics getAnalytics(
            UUID userId,
            HttpSession session,
            LocalDate requestedFrom,
            LocalDate requestedTo) {
        Tenant tenant = accessService.requireOwnerOrAdmin(userId, session);
        LocalDate to = requestedTo == null ? LocalDate.now(ZoneOffset.UTC) : requestedTo;
        LocalDate from = requestedFrom == null ? to.minusDays(29) : requestedFrom;
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("Start date must not be after end date");
        }
        if (from.getYear() < 1 || to.getYear() > 9999
                || ChronoUnit.DAYS.between(from, to) > 365) {
            throw new IllegalArgumentException("Analytics date range must not exceed 366 days");
        }

        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("tenantId", tenant.getId())
                .addValue("fromInclusive", from.atStartOfDay().atOffset(ZoneOffset.UTC))
                .addValue("toExclusive", to.plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC));

        long total = scalarLong("""
                SELECT COUNT(*)
                FROM submissions s
                WHERE s.tenant_id = :tenantId
                """, parameters);
        long newSubmissions = scalarLong("""
                SELECT COUNT(*)
                FROM submissions s
                WHERE s.tenant_id = :tenantId
                  AND s.submitted_at >= :fromInclusive
                  AND s.submitted_at < :toExclusive
                """, parameters);

        List<ChartSlice> statuses = groupedChart("""
                SELECT s.status AS label, COUNT(*) AS count
                FROM submissions s
                WHERE s.tenant_id = :tenantId
                  AND s.submitted_at >= :fromInclusive
                  AND s.submitted_at < :toExclusive
                GROUP BY s.status
                ORDER BY count DESC, label
                """, parameters);

        List<DailyLeadCount> dailyLeads = dailyCounts(from, to, parameters);
        List<ChartSlice> widgetLeads = groupedChart("""
                SELECT w.name AS label, COUNT(*) AS count
                FROM submissions s
                JOIN widgets w ON w.tenant_id = s.tenant_id AND w.id = s.widget_id
                WHERE s.tenant_id = :tenantId
                  AND s.submitted_at >= :fromInclusive
                  AND s.submitted_at < :toExclusive
                GROUP BY w.id, w.name
                ORDER BY count DESC, label
                """, parameters);
        List<ChartSlice> priorities = groupedChart("""
                SELECT a.analysis_result ->> 'priority' AS label, COUNT(*) AS count
                FROM submissions s
                JOIN lead_analysis a
                  ON a.tenant_id = s.tenant_id AND a.submission_id = s.id
                WHERE s.tenant_id = :tenantId
                  AND s.submitted_at >= :fromInclusive
                  AND s.submitted_at < :toExclusive
                  AND a.status = 'COMPLETED'
                  AND a.analysis_result ->> 'priority' IN ('HIGH', 'MEDIUM', 'LOW')
                GROUP BY a.analysis_result ->> 'priority'
                ORDER BY CASE a.analysis_result ->> 'priority'
                             WHEN 'HIGH' THEN 1 WHEN 'MEDIUM' THEN 2 ELSE 3 END
                """, parameters);
        List<ChartSlice> categories = groupedChart("""
                SELECT a.analysis_result ->> 'category' AS label, COUNT(*) AS count
                FROM submissions s
                JOIN lead_analysis a
                  ON a.tenant_id = s.tenant_id AND a.submission_id = s.id
                WHERE s.tenant_id = :tenantId
                  AND s.submitted_at >= :fromInclusive
                  AND s.submitted_at < :toExclusive
                  AND a.status = 'COMPLETED'
                  AND NULLIF(a.analysis_result ->> 'category', '') IS NOT NULL
                GROUP BY a.analysis_result ->> 'category'
                ORDER BY count DESC, label
                """, parameters);

        Map<String, Object> analysisCounts = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) FILTER (WHERE a.status = 'COMPLETED') AS completed,
                       COUNT(*) FILTER (WHERE a.status = 'FAILED') AS failed,
                       COUNT(*) FILTER (WHERE a.status = 'PENDING') AS pending,
                       COUNT(*) FILTER (WHERE a.status = 'PROCESSING') AS processing,
                       COUNT(*) FILTER (WHERE a.status = 'SKIPPED') AS skipped
                FROM submissions s
                LEFT JOIN lead_analysis a
                  ON a.tenant_id = s.tenant_id AND a.submission_id = s.id
                WHERE s.tenant_id = :tenantId
                  AND s.submitted_at >= :fromInclusive
                  AND s.submitted_at < :toExclusive
                """, parameters);
        long completed = ((Number) analysisCounts.get("completed")).longValue();
        long failed = ((Number) analysisCounts.get("failed")).longValue();
        long terminalTotal = completed + failed;
        double completionRate = percentage(
                completed, terminalTotal);
        double failureRate = percentage(
                failed, terminalTotal);
        long pending = ((Number) analysisCounts.get("pending")).longValue();
        long processing = ((Number) analysisCounts.get("processing")).longValue();
        long skipped = ((Number) analysisCounts.get("skipped")).longValue();

        return new LeadAnalytics(
                from,
                to,
                total,
                newSubmissions,
                statuses,
                dailyLeads,
                widgetLeads,
                priorities,
                categories,
                completionRate,
                failureRate,
                pending,
                processing,
                skipped);
    }

    private List<DailyLeadCount> dailyCounts(
            LocalDate from,
            LocalDate to,
            MapSqlParameterSource parameters) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT (s.submitted_at AT TIME ZONE 'UTC')::date AS lead_date, COUNT(*) AS count
                FROM submissions s
                WHERE s.tenant_id = :tenantId
                  AND s.submitted_at >= :fromInclusive
                  AND s.submitted_at < :toExclusive
                GROUP BY lead_date
                ORDER BY lead_date
                """, parameters);
        Map<LocalDate, Long> counts = rows.stream().collect(java.util.stream.Collectors.toMap(
                row -> ((java.sql.Date) row.get("lead_date")).toLocalDate(),
                row -> ((Number) row.get("count")).longValue()));
        long maximum = counts.values().stream().mapToLong(Long::longValue).max().orElse(0);
        List<DailyLeadCount> daily = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            long count = counts.getOrDefault(day, 0L);
            daily.add(new DailyLeadCount(day, count, percentage(count, maximum)));
        }
        return List.copyOf(daily);
    }

    private List<ChartSlice> groupedChart(String sql, MapSqlParameterSource parameters) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql, parameters);
        long total = rows.stream()
                .mapToLong(row -> ((Number) row.get("count")).longValue())
                .sum();
        return rows.stream()
                .map(row -> new ChartSlice(
                        String.valueOf(row.get("label")),
                        ((Number) row.get("count")).longValue(),
                        percentage(((Number) row.get("count")).longValue(), total)))
                .toList();
    }

    private long scalarLong(String sql, MapSqlParameterSource parameters) {
        Number value = jdbcTemplate.queryForObject(sql, parameters, Number.class);
        return value == null ? 0 : value.longValue();
    }

    private double percentage(long value, long total) {
        if (total == 0) {
            return 0;
        }
        return Math.round((value * 1000.0 / total)) / 10.0;
    }
}
