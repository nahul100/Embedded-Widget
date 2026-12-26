package com.flyrank.platform.ai.settings;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.hibernate.annotations.Generated;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.generator.EventType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "tenant_ai_settings")
public class TenantAiSettings {

    @Id
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "monthly_budget_usd", nullable = false, precision = 12, scale = 6)
    private BigDecimal monthlyBudgetUsd = BigDecimal.ZERO;

    @Column(name = "privacy_disclosure_accepted", nullable = false)
    private boolean privacyDisclosureAccepted;

    @Column(name = "privacy_disclosure_version", length = 20)
    private String privacyDisclosureVersion;

    @Column(name = "privacy_disclosed_at")
    private OffsetDateTime privacyDisclosedAt;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected TenantAiSettings() {
    }

    public TenantAiSettings(UUID tenantId, boolean enabled, BigDecimal monthlyBudgetUsd) {
        this.tenantId = tenantId;
        this.enabled = enabled;
        this.monthlyBudgetUsd = monthlyBudgetUsd;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public BigDecimal getMonthlyBudgetUsd() {
        return monthlyBudgetUsd;
    }

    public boolean isPrivacyDisclosureAccepted() {
        return privacyDisclosureAccepted;
    }

    public String getPrivacyDisclosureVersion() {
        return privacyDisclosureVersion;
    }

    public OffsetDateTime getPrivacyDisclosedAt() {
        return privacyDisclosedAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void update(boolean enabled, BigDecimal monthlyBudgetUsd) {
        this.enabled = enabled;
        this.monthlyBudgetUsd = monthlyBudgetUsd;
    }
}
