package com.flyrank.platform.ai.analysis;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.ai.worker.enabled", havingValue = "true", matchIfMissing = true)
public class LeadAnalysisWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(LeadAnalysisWorker.class);

    private final LeadAnalysisClaimService claimService;
    private final LeadAnalysisProcessor processor;
    private final MeterRegistry meterRegistry;

    public LeadAnalysisWorker(
            LeadAnalysisClaimService claimService,
            LeadAnalysisProcessor processor,
            MeterRegistry meterRegistry) {
        this.claimService = claimService;
        this.processor = processor;
        this.meterRegistry = meterRegistry;
    }

    @Scheduled(fixedDelayString = "${app.ai.poll-interval-ms:5000}")
    public void processAvailableJobs() {
        try {
            for (ClaimedLeadAnalysis job : claimService.claimBatch()) {
                try {
                    processor.process(job);
                } catch (Exception exception) {
                    workerOutcome("processing_failure").increment();
                    LOGGER.error("Lead analysis job {} could not be processed ({})",
                            job.id(), exception.getClass().getSimpleName());
                }
            }
        } catch (Exception exception) {
            workerOutcome("claim_failure").increment();
            LOGGER.error("Lead analysis jobs could not be claimed ({})", exception.getClass().getSimpleName());
        }
    }

    private Counter workerOutcome(String outcome) {
        return Counter.builder("platform.ai.worker")
                .description("AI analysis worker outcomes")
                .tag("outcome", outcome)
                .register(meterRegistry);
    }
}
