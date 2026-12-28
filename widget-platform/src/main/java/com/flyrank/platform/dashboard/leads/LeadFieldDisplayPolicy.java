package com.flyrank.platform.dashboard.leads;

import java.util.Locale;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

@Component
public class LeadFieldDisplayPolicy {

    private static final List<String> APPROVED_FIELDS = List.of(
            "name",
            "fullname",
            "displayname",
            "customername",
            "firstname",
            "lastname",
            "email",
            "emailaddress",
            "phone",
            "phonenumber",
            "telephone",
            "mobilenumber",
            "mobile",
            "contactnumber",
            "company",
            "organization",
            "subject",
            "message",
            "details",
            "inquiry",
            "enquiry",
            "comments");

    private static final List<String> SEARCHABLE_PAYLOAD_FIELDS = List.of(
            "name", "fullName", "displayName", "customerName", "firstName", "lastName",
            "email", "emailAddress", "phone", "phoneNumber", "phone_number", "telephone",
            "mobileNumber", "mobile_number", "mobile", "contactNumber", "company",
            "organization", "subject", "message", "details", "inquiry", "enquiry", "comments");

    private static final Set<String> EXCLUDED_MARKERS = Set.of(
            "password",
            "secret",
            "token",
            "authorization",
            "apikey",
            "credential",
            "socialsecurity",
            "ssn",
            "taxid",
            "taxpayer",
            "passport",
            "driverlicense",
            "nationalid",
            "identitynumber",
            "nin",
            "bankaccount",
            "routingnumber",
            "iban",
            "swift",
            "creditcard",
            "cardnumber",
            "cvv",
            "accountnumber",
            "salary",
            "income",
            "revenue",
            "payment",
            "billing");

    private static final Set<String> INTERNAL_FIELDS = Set.of(
            "id",
            "tenantid",
            "widgetid",
            "submissionid",
            "userid",
            "publicid",
            "idempotencykey");

    public boolean isDisplayable(String rawFieldName) {
        if (rawFieldName == null || rawFieldName.isBlank()) {
            return false;
        }
        String normalized = normalize(rawFieldName);
        if (normalized.isEmpty()
                || INTERNAL_FIELDS.contains(normalized)
                || EXCLUDED_MARKERS.stream().anyMatch(normalized::contains)) {
            return false;
        }
        return APPROVED_FIELDS.contains(normalized);
    }

    public static List<String> searchablePayloadFields() {
        return SEARCHABLE_PAYLOAD_FIELDS;
    }

    public String normalize(String rawFieldName) {
        return rawFieldName == null
                ? ""
                : rawFieldName.replaceAll("[^A-Za-z0-9]", "")
                        .toLowerCase(Locale.ROOT);
    }
}
