package com.flyrank.platform.ai.usage;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import com.flyrank.platform.submission.Submission;
import com.flyrank.platform.tenant.Tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "ai_usage")
public class AiUsage {

    @Id
    @Generated(event = EventType.INSERT)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", nullable = false)
    private Tenant tenant;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "submission_id", nullable = false)
    private Submission submission;

    @Column(name = "provider", nullable = false, length = 40)
    private String provider;

    @Column(name = "model", nullable = false, length = 120)
    private String model;

    @Column(name = "input_tokens", nullable = false)
    private int inputTokens;

    @Column(name = "output_tokens", nullable = false)
    private int outputTokens;

    @Column(name = "estimated_input_tokens", nullable = false)
    private int estimatedInputTokens;

    @Column(name = "tokenizer", length = 20)
    private String tokenizer;

    @Column(name = "pricing_version", length = 64)
    private String pricingVersion;

    @Column(name = "input_price_usd_per_million", precision = 12, scale = 9)
    private BigDecimal inputPriceUsdPerMillion;

    @Column(name = "output_price_usd_per_million", precision = 12, scale = 9)
    private BigDecimal outputPriceUsdPerMillion;

    @Column(name = "estimated_cost_usd", nullable = false, precision = 12, scale = 9)
    private BigDecimal estimatedCostUsd;

    @Column(name = "reserved_cost_usd", nullable = false, precision = 12, scale = 9)
    private BigDecimal reservedCostUsd = BigDecimal.ZERO;

    @Column(name = "confirmed_cost_usd", nullable = false, precision = 12, scale = 9)
    private BigDecimal confirmedCostUsd = BigDecimal.ZERO;

    @Column(name = "unknown_cost_usd", nullable = false, precision = 12, scale = 9)
    private BigDecimal unknownCostUsd = BigDecimal.ZERO;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected AiUsage() {
    }

    public UUID getId() {
        return id;
    }

    public Tenant getTenant() {
        return tenant;
    }

    public Submission getSubmission() {
        return submission;
    }

    public String getProvider() {
        return provider;
    }

    public String getModel() {
        return model;
    }

    public int getInputTokens() {
        return inputTokens;
    }

    public int getOutputTokens() {
        return outputTokens;
    }

    public int getEstimatedInputTokens() {
        return estimatedInputTokens;
    }

    public String getTokenizer() {
        return tokenizer;
    }

    public String getPricingVersion() {
        return pricingVersion;
    }

    public BigDecimal getInputPriceUsdPerMillion() {
        return inputPriceUsdPerMillion;
    }

    public BigDecimal getOutputPriceUsdPerMillion() {
        return outputPriceUsdPerMillion;
    }

    public BigDecimal getEstimatedCostUsd() {
        return estimatedCostUsd;
    }

    public BigDecimal getReservedCostUsd() {
        return reservedCostUsd;
    }

    public BigDecimal getConfirmedCostUsd() {
        return confirmedCostUsd;
    }

    public BigDecimal getUnknownCostUsd() {
        return unknownCostUsd;
    }

    public String getStatus() {
        return status;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
