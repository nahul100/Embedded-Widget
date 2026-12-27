package com.flyrank.platform.ai.analysis;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.flyrank.platform.ai.provider.AIProvider;
import com.flyrank.platform.ai.provider.AIRequest;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class LeadAnalysisPreparationService {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final EnquiryTextExtractor enquiryTextExtractor;
    private final AiPricing pricing;
    private final AIProvider aiProvider;

    public LeadAnalysisPreparationService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            EnquiryTextExtractor enquiryTextExtractor,
            AiPricing pricing,
            AIProvider aiProvider) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.enquiryTextExtractor = enquiryTextExtractor;
        this.pricing = pricing;
        this.aiProvider = aiProvider;
    }

    @Transactional
    public PreparedLeadAnalysis prepare(ClaimedLeadAnalysis job) {
        List<TenantBudget> budgets = jdbcTemplate.query(
                """
                SELECT enabled, monthly_budget_usd, privacy_disclosure_accepted
                FROM tenant_ai_settings
                WHERE tenant_id = ?
                FOR UPDATE
                """,
                (resultSet, rowNumber) -> new TenantBudget(
                        resultSet.getBoolean("enabled"),
                        resultSet.getBigDecimal("monthly_budget_usd"),
                        resultSet.getBoolean("privacy_disclosure_accepted")),
                job.tenantId());
        if (budgets.isEmpty() || !budgets.getFirst().enabled()
                || !budgets.getFirst().privacyDisclosureAccepted()) {
            markSkipped(job, "AI analysis is disabled");
            return null;
        }

        String payloadJson = jdbcTemplate.query(
                "SELECT payload::text FROM submissions WHERE tenant_id = ? AND id = ?",
                resultSet -> resultSet.next() ? resultSet.getString(1) : null,
                job.tenantId(),
                job.submissionId());
        if (payloadJson == null) {
            markSkipped(job, "Submission is unavailable");
            return null;
        }

        final JsonNode payload;
        try {
            payload = objectMapper.readTree(payloadJson);
        } catch (Exception exception) {
            markSkipped(job, "Submission content is invalid");
            return null;
        }
        String enquiryText = enquiryTextExtractor.extract(payload);
        if (enquiryText.isBlank()) {
            markSkipped(job, "No enquiry text is available for analysis");
            return null;
        }
        if (!pricing.isConfigured()) {
            markSkipped(job, "AI token pricing is not configured");
            return null;
        }

        AiPricing.PricingSnapshot pricingSnapshot = pricing.snapshotForModel(aiProvider.modelName());
        int reservedInputTokens = pricingSnapshot.conservativeInputTokenReservation(enquiryText);
        BigDecimal reservedCost = pricingSnapshot.estimate(reservedInputTokens, AiPricing.MAX_OUTPUT_TOKENS);
        BigDecimal usedThisMonth = jdbcTemplate.queryForObject("""
                SELECT COALESCE(
                    SUM(reserved_cost_usd + confirmed_cost_usd + unknown_cost_usd),
                    0
                )
                FROM ai_usage
                WHERE tenant_id = ?
                  AND created_at >= date_trunc('month', CURRENT_TIMESTAMP)
                  AND status IN ('PROCESSING', 'SUCCEEDED', 'FAILED', 'UNRECONCILED')
                """, BigDecimal.class, job.tenantId());
        BigDecimal monthlyBudget = budgets.getFirst().monthlyBudgetUsd();
        if (usedThisMonth == null || usedThisMonth.add(reservedCost).compareTo(monthlyBudget) > 0) {
            markSkipped(job, "Monthly AI budget is exhausted");
            return null;
        }

        UUID usageId = jdbcTemplate.queryForObject("""
                INSERT INTO ai_usage (
                    tenant_id, submission_id, provider, model, input_tokens, output_tokens,
                    estimated_cost_usd, reserved_cost_usd,
                    confirmed_cost_usd, unknown_cost_usd, status, estimated_input_tokens,
                    tokenizer, pricing_version, input_price_usd_per_million, output_price_usd_per_million
                ) VALUES (?, ?, ?, ?, 0, 0, ?, ?, 0, 0, 'PROCESSING', ?, ?, ?, ?, ?)
                RETURNING id
                """,
                UUID.class,
                job.tenantId(),
                job.submissionId(),
                aiProvider.providerName(),
                aiProvider.modelName(),
                reservedCost,
                reservedCost,
                reservedInputTokens,
                pricingSnapshot.tokenizer(),
                pricingSnapshot.version(),
                pricingSnapshot.inputUsdPerMillion(),
                pricingSnapshot.outputUsdPerMillion());

        return new PreparedLeadAnalysis(
                job,
                usageId,
                new AIRequest(aiProvider.modelName(), enquiryText, AiPricing.MAX_OUTPUT_TOKENS),
                reservedCost,
                pricingSnapshot);
    }

    private void markSkipped(ClaimedLeadAnalysis job, String reason) {
        jdbcTemplate.update("""
                UPDATE lead_analysis
                SET status = 'SKIPPED', processing_started_at = NULL,
                    last_error = ?, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND tenant_id = ? AND status = 'PROCESSING' AND attempts = ?
                """, reason, job.id(), job.tenantId(), job.attempts());
    }

    private record TenantBudget(
            boolean enabled,
            BigDecimal monthlyBudgetUsd,
            boolean privacyDisclosureAccepted) {
    }
}
