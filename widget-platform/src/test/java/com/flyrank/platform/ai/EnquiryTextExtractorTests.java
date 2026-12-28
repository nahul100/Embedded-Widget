package com.flyrank.platform.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import com.flyrank.platform.ai.analysis.EnquiryTextExtractor;

import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class EnquiryTextExtractorTests {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final EnquiryTextExtractor extractor = new EnquiryTextExtractor();

    @Test
    void extractsOnlyEnquiryTextAndRedactsCommonIdentifiers() throws Exception {
        var payload = objectMapper.readTree("""
                {
                  "name":"Ada Lovelace",
                  "address":"10 Main Street",
                  "email":"ada@example.test",
                  "phone":"+1 415 555 0133",
                  "message":"My name is Ada Lovelace. Address: 10 Main Street. My SSN is 123-45-6789. Card 4111111111111111. I earn $125000 USD."
                }
                """);

        String enquiry = extractor.extract(payload);

        assertThat(enquiry)
                .doesNotContain("Ada Lovelace")
                .doesNotContain("123-45-6789")
                .doesNotContain("4111111111111111")
                .doesNotContain("$125000")
                .doesNotContain("10 Main Street")
                .contains("[redacted");
    }

    @Test
    void excludesNamesAddressesPhoneAndFinancialFieldsOutsideEnquiryKeys() throws Exception {
        var payload = objectMapper.readTree("""
                {
                  "name":"Ada Lovelace",
                  "address":"10 Main Street",
                  "phone":"+1 415 555 0133",
                  "billingAmount":"125000 USD",
                  "message":"I want information about enterprise pricing"
                }
                """);

        String enquiry = extractor.extract(payload);

        assertThat(enquiry).isEqualTo("I want information about enterprise pricing");
    }
}
