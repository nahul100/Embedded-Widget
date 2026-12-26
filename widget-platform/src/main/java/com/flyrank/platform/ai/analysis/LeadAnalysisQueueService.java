package com.flyrank.platform.ai.analysis;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LeadAnalysisQueueService {

    private final JdbcTemplate jdbcTemplate;

    public LeadAnalysisQueueService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public void enqueueIfEnabled(UUID tenantId, UUID submissionId) {
        jdbcTemplate.update("""
                INSERT INTO lead_analysis (tenant_id, submission_id, status)
                SELECT ?, ?, 'PENDING'
                FROM tenant_ai_settings
                WHERE tenant_id = ? AND enabled = TRUE
                  AND privacy_disclosure_accepted = TRUE
                ON CONFLICT (tenant_id, submission_id) DO NOTHING
                """, tenantId, submissionId, tenantId);
    }
}
