package com.flyrank.platform.ai.analysis;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AiPricing {

    public static final int MAX_OUTPUT_TOKENS = 300;
    private static final int PROMPT_OVERHEAD_TOKENS = 1024;
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    private final BigDecimal inputUsdPerMillion;
    private final BigDecimal outputUsdPerMillion;

    public AiPricing(
            @Value("${app.ai.pricing.input-usd-per-million:0}") BigDecimal inputUsdPerMillion,
            @Value("${app.ai.pricing.output-usd-per-million:0}") BigDecimal outputUsdPerMillion) {
        if (inputUsdPerMillion.signum() < 0 || outputUsdPerMillion.signum() < 0) {
            throw new IllegalArgumentException("AI token prices must not be negative");
        }
        this.inputUsdPerMillion = inputUsdPerMillion;
        this.outputUsdPerMillion = outputUsdPerMillion;
    }

    public int conservativeInputTokenReservation(String prompt) {
        int utf8Bytes = prompt.getBytes(StandardCharsets.UTF_8).length;
        return Math.addExact(utf8Bytes, PROMPT_OVERHEAD_TOKENS);
    }

    public BigDecimal estimate(int inputTokens, int outputTokens) {
        if (inputUsdPerMillion.signum() == 0 && outputUsdPerMillion.signum() == 0) {
            throw new IllegalStateException("AI token pricing must be configured");
        }
        return inputUsdPerMillion.multiply(BigDecimal.valueOf(inputTokens))
                .add(outputUsdPerMillion.multiply(BigDecimal.valueOf(outputTokens)))
                .divide(MILLION, 9, RoundingMode.CEILING);
    }

    public BigDecimal actualCost(int inputTokens, int outputTokens) {
        return estimate(inputTokens, outputTokens);
    }
}
