package com.flyrank.platform.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import com.flyrank.platform.ai.analysis.AiPricing;

@Tag("unit")
class AiPricingTests {

    @Test
    void selectsModelAppropriateTokenizerAndCountsUnicodePrompt() {
        AiPricing pricing = new AiPricing(
                new BigDecimal("2.50"),
                new BigDecimal("10.00"),
                "");

        AiPricing.PricingSnapshot snapshot = pricing.snapshotForModel("gpt-4o-mini");

        assertThat(snapshot.tokenizer()).isEqualTo("o200k_base");
        assertThat(snapshot.conservativeInputTokenReservation("Hello, café 世界"))
                .isGreaterThan(64);
    }

    @Test
    void pricingSnapshotVersionChangesWhenConfiguredPricesChange() {
        AiPricing firstPricing = new AiPricing(
                new BigDecimal("2.50"),
                new BigDecimal("10.00"),
                "o200k_base");
        AiPricing changedPricing = new AiPricing(
                new BigDecimal("2.60"),
                new BigDecimal("10.00"),
                "o200k_base");

        assertThat(firstPricing.snapshotForModel("gpt-custom").version())
                .isNotEqualTo(changedPricing.snapshotForModel("gpt-custom").version());
    }

    @Test
    void rejectsUnsupportedModelAndInvalidPrices() {
        AiPricing pricing = new AiPricing(
                new BigDecimal("1"),
                new BigDecimal("1"),
                "");
        assertThatThrownBy(() -> pricing.snapshotForModel("custom-unknown-model"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tokenizer mapping");

        assertThatThrownBy(() -> new AiPricing(
                new BigDecimal("-1"),
                BigDecimal.ONE,
                "o200k_base"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("price");
    }

    @Test
    void reportsMissingRatesSoJobsCanSkipInsteadOfCallingUnpriced() {
        AiPricing pricing = new AiPricing(BigDecimal.ZERO, BigDecimal.ZERO, "o200k_base");

        assertThat(pricing.isConfigured()).isFalse();
    }
}
