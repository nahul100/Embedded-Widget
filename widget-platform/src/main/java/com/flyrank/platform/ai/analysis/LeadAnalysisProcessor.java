package com.flyrank.platform.ai.analysis;

import java.math.BigDecimal;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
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
    private final LeadAnalysisLeaseService leaseService;
    private final long leaseHeartbeatMs;

    public LeadAnalysisProcessor(
            LeadAnalysisPreparationService preparationService,
            LeadAnalysisStatusService statusService,
            AIProvider aiProvider,
            AnalysisResultValidator resultValidator,
            AiPricing pricing,
            LeadAnalysisLeaseService leaseService,
            @Value("${app.ai.lease-heartbeat-ms:30000}") long leaseHeartbeatMs) {
        this.preparationService = preparationService;
        this.statusService = statusService;
        this.aiProvider = aiProvider;
        this.resultValidator = resultValidator;
        this.pricing = pricing;
        this.leaseService = leaseService;
        if (leaseHeartbeatMs < 1) {
            throw new IllegalArgumentException("AI lease heartbeat interval must be positive");
        }
        this.leaseHeartbeatMs = leaseHeartbeatMs;
    }

    public void process(ClaimedLeadAnalysis job) {
        PreparedLeadAnalysis prepared = null;
        AIResponse response = null;
        BigDecimal actualCost = null;
        ScheduledExecutorService heartbeatExecutor = null;
        ScheduledFuture<?> heartbeat = null;
        try {
            prepared = preparationService.prepare(job);
            if (prepared == null) {
                return;
            }

            heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "lead-analysis-lease-" + job.id());
                thread.setDaemon(true);
                return thread;
            });
            heartbeat = heartbeatExecutor.scheduleAtFixedRate(
                    () -> leaseService.renew(job),
                    leaseHeartbeatMs,
                    leaseHeartbeatMs,
                    TimeUnit.MILLISECONDS);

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
        } finally {
            if (heartbeat != null) {
                heartbeat.cancel(true);
            }
            if (heartbeatExecutor != null) {
                heartbeatExecutor.shutdownNow();
            }
        }
    }
}
