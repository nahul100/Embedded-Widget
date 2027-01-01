package com.flyrank.platform.ai.analysis;

import java.math.BigDecimal;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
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
    private final LeadAnalysisLeaseService leaseService;
    private final MeterRegistry meterRegistry;
    private final long leaseHeartbeatMs;
    private final Counter completedAnalyses;
    private final Counter failedAnalyses;
    private final Counter skippedAnalyses;
    private final Counter statusFailureAnalyses;

    public LeadAnalysisProcessor(
            LeadAnalysisPreparationService preparationService,
            LeadAnalysisStatusService statusService,
            AIProvider aiProvider,
            AnalysisResultValidator resultValidator,
            LeadAnalysisLeaseService leaseService,
            MeterRegistry meterRegistry,
            @Value("${app.ai.lease-heartbeat-ms:30000}") long leaseHeartbeatMs) {
        this.preparationService = preparationService;
        this.statusService = statusService;
        this.aiProvider = aiProvider;
        this.resultValidator = resultValidator;
        this.leaseService = leaseService;
        this.meterRegistry = meterRegistry;
        this.completedAnalyses = analysisCounter(meterRegistry, "success");
        this.failedAnalyses = analysisCounter(meterRegistry, "failure");
        this.skippedAnalyses = analysisCounter(meterRegistry, "skipped");
        this.statusFailureAnalyses = analysisCounter(meterRegistry, "status_failure");
        if (leaseHeartbeatMs < 1) {
            throw new IllegalArgumentException("AI lease heartbeat interval must be positive");
        }
        this.leaseHeartbeatMs = leaseHeartbeatMs;
    }

    public void process(ClaimedLeadAnalysis job) {
        Timer.Sample timer = Timer.start(meterRegistry);
        String outcome = "failure";
        PreparedLeadAnalysis prepared = null;
        AIResponse response = null;
        BigDecimal actualCost = null;
        ScheduledExecutorService heartbeatExecutor = null;
        ScheduledFuture<?> heartbeat = null;
        try {
            prepared = preparationService.prepare(job);
            if (prepared == null) {
                skippedAnalyses.increment();
                outcome = "skipped";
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
            actualCost = prepared.pricingSnapshot().estimate(response.inputTokens(), response.outputTokens());
            var safeResult = resultValidator.validate(response.result());
            boolean statusUpdated = statusService.complete(
                    prepared,
                    safeResult,
                    response.inputTokens(),
                    response.outputTokens(),
                    actualCost);
            if (!statusUpdated) {
                statusFailureAnalyses.increment();
                outcome = "status_failure";
                return;
            }
            completedAnalyses.increment();
            outcome = "success";
        } catch (Exception exception) {
            failedAnalyses.increment();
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
            timer.stop(Timer.builder("platform.ai.analysis.duration")
                    .tag("outcome", outcome)
                    .register(meterRegistry));
        }
    }

    private Counter analysisCounter(MeterRegistry registry, String outcome) {
        return Counter.builder("platform.ai.analysis")
                .description("AI lead analysis outcomes")
                .tag("outcome", outcome)
                .register(registry);
    }
}
