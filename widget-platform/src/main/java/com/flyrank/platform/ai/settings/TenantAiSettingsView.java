package com.flyrank.platform.ai.settings;

import java.math.BigDecimal;

public record TenantAiSettingsView(
        boolean enabled,
        BigDecimal monthlyBudgetUsd,
        boolean privacyDisclosureAccepted,
        String privacyDisclosureVersion) {
}
