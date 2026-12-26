package com.flyrank.platform.ai.settings;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

public class TenantAiSettingsForm {

    private boolean enabled;

    @NotNull
    @DecimalMin(value = "0.00")
    @Digits(integer = 6, fraction = 6)
    private BigDecimal monthlyBudgetUsd = BigDecimal.ZERO;

    private boolean privacyDisclosureAccepted;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public BigDecimal getMonthlyBudgetUsd() {
        return monthlyBudgetUsd;
    }

    public void setMonthlyBudgetUsd(BigDecimal monthlyBudgetUsd) {
        this.monthlyBudgetUsd = monthlyBudgetUsd;
    }

    public boolean isPrivacyDisclosureAccepted() {
        return privacyDisclosureAccepted;
    }

    public void setPrivacyDisclosureAccepted(boolean privacyDisclosureAccepted) {
        this.privacyDisclosureAccepted = privacyDisclosureAccepted;
    }
}
