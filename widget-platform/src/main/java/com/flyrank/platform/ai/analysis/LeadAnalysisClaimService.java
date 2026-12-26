package com.flyrank.platform.ai.analysis;

import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LeadAnalysisClaimService {

    private static final String CLAIM_SQL = """
            WITH candidates AS (
                SELECT id
                FROM lead_analysis
                WHERE (status = 'PENDING' AND available_at <= CURRENT_TIMESTAMP AND attempts < ?)
                   OR (status = 'PROCESSING'
                       AND processing_started_at <= CURRENT_TIMESTAMP - (? * INTERVAL '1 second')
                       AND attempts < ?)
                ORDER BY available_at, created_at
                FOR UPDATE SKIP LOCKED
                LIMIT ?
            )
            UPDATE lead_analysis analysis
            SET status = 'PROCESSING',
                attempts = analysis.attempts + 1,
                processing_started_at = CURRENT_TIMESTAMP,
                updated_at = CURRENT_TIMESTAMP
            FROM candidates
            WHERE analysis.id = candidates.id
            RETURNING analysis.id, analysis.tenant_id, analysis.submission_id, analysis.attempts
            """;

    private final JdbcTemplate jdbcTemplate;
    private final int batchSize;
    private final int maxAttempts;
    private final long processingLeaseSeconds;

    public LeadAnalysisClaimService(
            JdbcTemplate jdbcTemplate,
            @Value("${app.ai.batch-size:10}") int batchSize,
            @Value("${app.ai.max-attempts:4}") int maxAttempts,
            @Value("${app.ai.processing-lease-seconds:180}") long processingLeaseSeconds,
            @Value("${app.ai.lease-heartbeat-ms:30000}") long heartbeatIntervalMs,
            @Value("${openai.read-timeout-ms:15000}") long providerReadTimeoutMs) {
        if (batchSize < 1 || maxAttempts < 1 || processingLeaseSeconds < 1) {
            throw new IllegalArgumentException("AI worker settings must be positive");
        }
        long leaseMillis = processingLeaseSeconds * 1000L;
        if (heartbeatIntervalMs < 1 || providerReadTimeoutMs < 1
                || leaseMillis <= providerReadTimeoutMs + heartbeatIntervalMs) {
            throw new IllegalArgumentException(
                    "AI processing lease must exceed provider timeout plus lease heartbeat interval");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
        this.processingLeaseSeconds = processingLeaseSeconds;
    }

    @Transactional
    public List<ClaimedLeadAnalysis> claimBatch() {
        List<ExpiredAnalysis> expired = jdbcTemplate.query("""
                SELECT id, tenant_id, submission_id, attempts
                FROM lead_analysis
                WHERE status = 'PROCESSING'
                  AND processing_started_at <= CURRENT_TIMESTAMP - (? * INTERVAL '1 second')
                ORDER BY processing_started_at
                FOR UPDATE SKIP LOCKED
                LIMIT ?
                """,
                (resultSet, rowNumber) -> new ExpiredAnalysis(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getObject("tenant_id", UUID.class),
                        resultSet.getObject("submission_id", UUID.class),
                        resultSet.getInt("attempts")),
                processingLeaseSeconds,
                batchSize);
        for (ExpiredAnalysis analysis : expired) {
            jdbcTemplate.update("""
                    UPDATE ai_usage
                    SET estimated_cost_usd = reserved_cost_usd,
                        unknown_cost_usd = reserved_cost_usd,
                        reserved_cost_usd = 0,
                        confirmed_cost_usd = 0,
                        status = 'UNRECONCILED'
                    WHERE tenant_id = ? AND submission_id = ? AND status = 'PROCESSING'
                    """, analysis.tenantId(), analysis.submissionId());
            if (analysis.attempts() >= maxAttempts) {
                jdbcTemplate.update("""
                        UPDATE lead_analysis
                        SET status = 'FAILED',
                            last_error = 'Processing lease expired after maximum attempts',
                            processing_started_at = NULL,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE id = ? AND status = 'PROCESSING' AND attempts = ?
                        """, analysis.id(), analysis.attempts());
            }
        }

        return jdbcTemplate.query(
                CLAIM_SQL,
                (resultSet, rowNumber) -> new ClaimedLeadAnalysis(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getObject("tenant_id", UUID.class),
                        resultSet.getObject("submission_id", UUID.class),
                        resultSet.getInt("attempts")),
                maxAttempts,
                processingLeaseSeconds,
                maxAttempts,
                batchSize);
    }

    private record ExpiredAnalysis(UUID id, UUID tenantId, UUID submissionId, int attempts) {
    }
}
