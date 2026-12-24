package com.flyrank.platform.ai.analysis;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpSession;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.tenant.service.TenantManagerAccessService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class SubmissionAnalysisDashboardService {

    private final TenantManagerAccessService accessService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public SubmissionAnalysisDashboardService(
            TenantManagerAccessService accessService,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper) {
        this.accessService = accessService;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<SubmissionAnalysisView> getSubmissions(UUID userId, HttpSession session) {
        Tenant tenant = accessService.requireOwnerOrAdmin(userId, session);
        return jdbcTemplate.query("""
                SELECT s.id, s.submitted_at,
                       COALESCE(a.status, 'NOT_QUEUED') AS analysis_status,
                       a.analysis_result::text AS analysis_result
                FROM submissions s
                LEFT JOIN lead_analysis a
                    ON a.tenant_id = s.tenant_id AND a.submission_id = s.id
                WHERE s.tenant_id = ?
                ORDER BY s.submitted_at DESC
                LIMIT 200
                """,
                (resultSet, rowNumber) -> mapRow(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getObject("submitted_at", OffsetDateTime.class),
                        resultSet.getString("analysis_status"),
                        resultSet.getString("analysis_result")),
                tenant.getId());
    }

    private SubmissionAnalysisView mapRow(
            UUID id,
            OffsetDateTime submittedAt,
            String status,
            String resultJson) {
        JsonNode result = null;
        if (resultJson != null) {
            try {
                result = objectMapper.readTree(resultJson);
            } catch (Exception exception) {
                throw new IllegalStateException("Stored lead analysis is invalid", exception);
            }
        }
        return new SubmissionAnalysisView(
                id,
                submittedAt,
                status,
                text(result, "category"),
                text(result, "intent"),
                text(result, "summary"),
                text(result, "priority"));
    }

    private String text(JsonNode node, String key) {
        return node == null ? "" : node.path(key).asStringOpt().orElse("");
    }
}
