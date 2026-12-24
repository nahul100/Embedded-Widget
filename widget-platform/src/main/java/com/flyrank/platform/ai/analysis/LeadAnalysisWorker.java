package com.flyrank.platform.ai.analysis;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class LeadAnalysisWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(LeadAnalysisWorker.class);

    private final LeadAnalysisClaimService claimService;
    private final LeadAnalysisProcessor processor;

    public LeadAnalysisWorker(LeadAnalysisClaimService claimService, LeadAnalysisProcessor processor) {
        this.claimService = claimService;
        this.processor = processor;
    }

    @Scheduled(fixedDelayString = "${app.ai.poll-interval-ms:5000}")
    public void processAvailableJobs() {
        try {
            for (ClaimedLeadAnalysis job : claimService.claimBatch()) {
                try {
                    processor.process(job);
                } catch (Exception exception) {
                    LOGGER.error("Lead analysis job {} could not be processed ({})",
                            job.id(), exception.getClass().getSimpleName());
                }
            }
        } catch (Exception exception) {
            LOGGER.error("Lead analysis jobs could not be claimed ({})", exception.getClass().getSimpleName());
        }
    }
}
