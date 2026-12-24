package com.flyrank.platform.ai.analysis;

import java.math.BigDecimal;

import org.springframework.stereotype.Service;

import com.flyrank.platform.ai.provider.AIProvider;
import com.flyrank.platform.ai.provider.AIResponse;

@Service
public class LeadAnalysisProcessor {

    private final LeadAnalysisPreparationService preparationService;
    private final LeadAnalysisStatusService statusService;
    private final AIProvider aiProvider;
    private final AnalysisResultValidator resultValidator;
    private final AiPricing pricing;

    public LeadAnalysisProcessor(
            LeadAnalysisPreparationService preparationService,
            LeadAnalysisStatusService statusService,
            AIProvider aiProvider,
            AnalysisResultValidator resultValidator,
            AiPricing pricing) {
        this.preparationService = preparationService;
        this.statusService = statusService;
        this.aiProvider = aiProvider;
        this.resultValidator = resultValidator;
        this.pricing = pricing;
    }

    public void process(ClaimedLeadAnalysis job) {
        PreparedLeadAnalysis prepared = null;
        AIResponse response = null;
        BigDecimal actualCost = null;
        try {
            prepared = preparationService.prepare(job);
            if (prepared == null) {
                return;
            }

            response = aiProvider.analyze(prepared.request());
            actualCost = pricing.actualCost(response.inputTokens(), response.outputTokens());
            var safeResult = resultValidator.validate(response.result());
            statusService.complete(
                    prepared,
                    safeResult,
                    response.inputTokens(),
                    response.outputTokens(),
                    actualCost);
        } catch (Exception exception) {
            statusService.fail(
                    job,
                    prepared,
                    exception,
                    response == null ? 0 : response.inputTokens(),
                    response == null ? 0 : response.outputTokens(),
                    actualCost);
        }
    }
}
