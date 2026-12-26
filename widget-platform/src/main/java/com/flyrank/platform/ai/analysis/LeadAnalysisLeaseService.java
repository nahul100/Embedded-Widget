package com.flyrank.platform.ai.analysis;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LeadAnalysisLeaseService {

    private final JdbcTemplate jdbcTemplate;

    public LeadAnalysisLeaseService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public boolean renew(ClaimedLeadAnalysis job) {
        int updated = jdbcTemplate.update("""
                UPDATE lead_analysis
                SET processing_started_at = CURRENT_TIMESTAMP,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND tenant_id = ? AND status = 'PROCESSING' AND attempts = ?
                """,
                job.id(),
                job.tenantId(),
                job.attempts());
        return updated == 1;
    }
}
