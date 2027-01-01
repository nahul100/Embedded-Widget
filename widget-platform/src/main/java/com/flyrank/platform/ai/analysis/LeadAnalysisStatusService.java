package com.flyrank.platform.ai.analysis;

import java.math.BigDecimal;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class LeadAnalysisStatusService {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final int maxAttempts;
    private final long retryBaseSeconds;
    private final long retryMaxSeconds;

    public LeadAnalysisStatusService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            @Value("${app.ai.max-attempts:4}") int maxAttempts,
            @Value("${app.ai.retry-base-seconds:10}") long retryBaseSeconds,
            @Value("${app.ai.retry-max-seconds:1800}") long retryMaxSeconds) {
        if (maxAttempts < 1 || retryBaseSeconds < 1 || retryMaxSeconds < retryBaseSeconds) {
            throw new IllegalArgumentException("AI retry settings are invalid");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.maxAttempts = maxAttempts;
        this.retryBaseSeconds = retryBaseSeconds;
        this.retryMaxSeconds = retryMaxSeconds;
    }

    @Transactional
    public boolean complete(
            PreparedLeadAnalysis prepared,
            JsonNode result,
            int inputTokens,
            int outputTokens,
            BigDecimal actualCost) {
        int completed = jdbcTemplate.update("""
                UPDATE lead_analysis
                SET status = 'COMPLETED', analysis_result = ?::jsonb,
                    processing_started_at = NULL, last_error = NULL, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND tenant_id = ? AND status = 'PROCESSING' AND attempts = ?
                """,
                objectMapper.writeValueAsString(result),
                prepared.job().id(),
                prepared.job().tenantId(),
                prepared.job().attempts());
        if (completed == 0) {
            return false;
        }

        jdbcTemplate.update("""
                UPDATE ai_usage
                SET input_tokens = ?, output_tokens = ?,
                    estimated_cost_usd = ?, confirmed_cost_usd = ?,
                    reserved_cost_usd = 0, unknown_cost_usd = 0,
                    status = 'SUCCEEDED'
                WHERE id = ? AND tenant_id = ? AND status = 'PROCESSING'
                """,
                inputTokens, outputTokens, actualCost, actualCost,
                prepared.usageId(), prepared.job().tenantId());
        return true;
    }

    @Transactional
    public void fail(
            ClaimedLeadAnalysis job,
            PreparedLeadAnalysis prepared,
            Exception failure,
            int inputTokens,
            int outputTokens,
            BigDecimal actualCost) {
        boolean terminal = job.attempts() >= maxAttempts;
        long delay = retryDelay(job.attempts());
        String errorCode = failure.getClass().getSimpleName();
        if (errorCode.length() > 120) {
            errorCode = errorCode.substring(0, 120);
        }
        int updated = jdbcTemplate.update("""
                UPDATE lead_analysis
                SET status = ?, available_at = CURRENT_TIMESTAMP + (? * INTERVAL '1 second'),
                    processing_started_at = NULL, last_error = ?, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND tenant_id = ? AND status = 'PROCESSING' AND attempts = ?
                """,
                terminal ? "FAILED" : "PENDING",
                delay,
                errorCode,
                job.id(),
                job.tenantId(),
                job.attempts());
        if (updated == 0) {
            return;
        }

        if (prepared != null) {
            if (actualCost == null) {
                jdbcTemplate.update("""
                        UPDATE ai_usage
                        SET input_tokens = ?, output_tokens = ?,
                            estimated_cost_usd = ?, unknown_cost_usd = ?,
                            reserved_cost_usd = 0, confirmed_cost_usd = 0,
                            input_price_usd_per_million = ?, output_price_usd_per_million = ?,
                            status = 'UNRECONCILED'
                        WHERE id = ? AND tenant_id = ? AND status = 'PROCESSING'
                        """,
                        inputTokens,
                        outputTokens,
                        prepared.reservedCostUsd(),
                        prepared.reservedCostUsd(),
                        prepared.pricingSnapshot().inputUsdPerMillion(),
                        prepared.pricingSnapshot().outputUsdPerMillion(),
                        prepared.usageId(),
                        job.tenantId());
            } else {
                jdbcTemplate.update("""
                        UPDATE ai_usage
                        SET input_tokens = ?, output_tokens = ?,
                            estimated_cost_usd = ?, confirmed_cost_usd = ?,
                            reserved_cost_usd = 0, unknown_cost_usd = 0,
                            input_price_usd_per_million = ?, output_price_usd_per_million = ?,
                            status = 'FAILED'
                        WHERE id = ? AND tenant_id = ? AND status = 'PROCESSING'
                        """,
                        inputTokens,
                        outputTokens,
                        actualCost,
                        actualCost,
                        prepared.pricingSnapshot().inputUsdPerMillion(),
                        prepared.pricingSnapshot().outputUsdPerMillion(),
                        prepared.usageId(),
                        job.tenantId());
            }
        }
    }

    private long retryDelay(int attempts) {
        long delay = retryBaseSeconds;
        for (int attempt = 1; attempt < attempts && delay < retryMaxSeconds; attempt++) {
            delay = delay > retryMaxSeconds / 2 ? retryMaxSeconds : delay * 2;
        }
        return Math.min(delay, retryMaxSeconds);
    }
}
