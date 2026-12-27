package com.flyrank.platform.ai.analysis;

import java.math.BigDecimal;
import java.util.UUID;

import com.flyrank.platform.ai.provider.AIRequest;

public record PreparedLeadAnalysis(
        ClaimedLeadAnalysis job,
        UUID usageId,
        AIRequest request,
        BigDecimal reservedCostUsd,
        AiPricing.PricingSnapshot pricingSnapshot) {
}
