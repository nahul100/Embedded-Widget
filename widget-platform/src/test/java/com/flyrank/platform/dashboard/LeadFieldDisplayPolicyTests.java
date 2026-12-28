package com.flyrank.platform.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import com.flyrank.platform.dashboard.leads.LeadFieldDisplayPolicy;

@Tag("unit")
class LeadFieldDisplayPolicyTests {

    private final LeadFieldDisplayPolicy policy = new LeadFieldDisplayPolicy();

    @Test
    void allowsNameEmailPhoneAndCommonEnquiryFields() {
        assertThat(policy.isDisplayable("name")).isTrue();
        assertThat(policy.isDisplayable("displayName")).isTrue();
        assertThat(policy.isDisplayable("emailAddress")).isTrue();
        assertThat(policy.isDisplayable("phone")).isTrue();
        assertThat(policy.isDisplayable("phone_number")).isTrue();
        assertThat(policy.isDisplayable("message")).isTrue();
        assertThat(policy.isDisplayable("company")).isTrue();
    }

    @Test
    void excludesFinancialGovernmentSecretAndInternalFields() {
        assertThat(policy.isDisplayable("credit_card")).isFalse();
        assertThat(policy.isDisplayable("cardNumber")).isFalse();
        assertThat(policy.isDisplayable("social_security_number")).isFalse();
        assertThat(policy.isDisplayable("passportNumber")).isFalse();
        assertThat(policy.isDisplayable("salary")).isFalse();
        assertThat(policy.isDisplayable("apiKey")).isFalse();
        assertThat(policy.isDisplayable("tenantId")).isFalse();
        assertThat(policy.isDisplayable("custom_unapproved_field")).isFalse();
    }
}
