package com.flyrank.platform.ai.analysis;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;

@Component
public class EnquiryTextExtractor {

    private static final Set<String> ENQUIRY_KEYS =
            Set.of("message", "enquiry", "inquiry", "question", "details", "description", "comment", "subject");
    private static final Pattern EMAIL = Pattern.compile("(?i)[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}");
    private static final Pattern PHONE =
            Pattern.compile("(?<![\\w])(?:\\+?\\d[\\d().\\s-]{6,}\\d)(?![\\w])");
    private static final Pattern SSN = Pattern.compile("(?<!\\d)\\d{3}-\\d{2}-\\d{4}(?!\\d)");
    private static final Pattern IBAN = Pattern.compile("(?i)\\b[A-Z]{2}\\d{2}[A-Z0-9]{11,30}\\b");
    private static final Pattern US_POSTAL = Pattern.compile("(?<!\\d)\\d{5}(?:-\\d{4})?(?!\\d)");
    private static final Pattern STREET_ADDRESS = Pattern.compile(
            "(?i)\\b\\d{1,6}\\s+[A-Za-z0-9.'-]+(?:\\s+[A-Za-z0-9.'-]+){0,5}\\s+(?:Street|St|Avenue|Ave|Road|Rd|Boulevard|Blvd|Lane|Ln|Drive|Dr|Court|Ct|Way|Parkway|Pkwy)\\b");
    private static final Pattern LABELED_NAME = Pattern.compile(
            "(?i)(?:\\b(?:my\\s+)?name\\s+is\\b|\\b(?:full\\s+)?name\\s*[:=]\\s*)[^,;\\n]{1,80}");
    private static final Pattern LABELED_ADDRESS = Pattern.compile(
            "(?i)\\b(?:address|home\\s+address|mailing\\s+address)\\s*[:=]\\s*[^,;\\n]{1,120}");
    private static final Pattern FINANCIAL_DETAIL = Pattern.compile(
            "(?i)\\b(?:credit\\s*card|debit\\s*card|card\\s*number|account\\s*number|routing\\s*number|bank\\s*account|cvv|pin|tax\\s*id|iban)\\b\\s*[:=]?\\s*[A-Z0-9* -]{4,34}");
    private static final Pattern CURRENCY_AMOUNT = Pattern.compile(
            "(?i)(?:[$€£]\\s?\\d+(?:[\\d,.]*\\d)?|\\b\\d+(?:[\\d,.]*\\d)?\\s+(?:USD|EUR|GBP)\\b)");
    private static final Pattern NUMBER_SEQUENCE = Pattern.compile(
            "(?<!\\d)(?:\\d[ -]*){13,19}(?!\\d)");
    private static final int MAX_ENQUIRY_BYTES = 8000;

    public String extract(JsonNode payload) {
        if (payload == null || !payload.isObject()) {
            return "";
        }

        List<String> enquiries = new ArrayList<>();
        int remainingBytes = MAX_ENQUIRY_BYTES;
        for (var property : payload.properties()) {
            String key = property.getKey().toLowerCase(Locale.ROOT);
            if (!ENQUIRY_KEYS.contains(key)) {
                continue;
            }
            String value = property.getValue().asStringOpt().orElse("").strip();
            if (value.isEmpty()) {
                continue;
            }
            String redacted = redact(value);
            byte[] bytes = redacted.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > remainingBytes) {
                redacted = new String(bytes, 0, remainingBytes, StandardCharsets.UTF_8);
                while (redacted.endsWith("\uFFFD")) {
                    redacted = redacted.substring(0, redacted.length() - 1);
                }
                remainingBytes = 0;
            } else {
                remainingBytes -= bytes.length;
            }
            if (!redacted.isBlank()) {
                enquiries.add(redacted);
            }
            if (remainingBytes == 0) {
                break;
            }
        }
        return String.join("\n", enquiries);
    }

    String redact(String value) {
        String redacted = EMAIL.matcher(value).replaceAll("[redacted email]");
        redacted = PHONE.matcher(redacted).replaceAll("[redacted phone]");
        redacted = SSN.matcher(redacted).replaceAll("[redacted identifier]");
        redacted = IBAN.matcher(redacted).replaceAll("[redacted financial identifier]");
        redacted = US_POSTAL.matcher(redacted).replaceAll("[redacted postal code]");
        redacted = STREET_ADDRESS.matcher(redacted).replaceAll("[redacted address]");
        redacted = LABELED_NAME.matcher(redacted).replaceAll("[redacted name]");
        redacted = LABELED_ADDRESS.matcher(redacted).replaceAll("[redacted address]");
        redacted = FINANCIAL_DETAIL.matcher(redacted).replaceAll("[redacted financial detail]");
        redacted = CURRENCY_AMOUNT.matcher(redacted).replaceAll("[redacted financial detail]");
        redacted = NUMBER_SEQUENCE.matcher(redacted).replaceAll(match -> isLuhn(match.group())
                ? "[redacted financial identifier]"
                : match.group());
        return redacted;
    }

    private boolean isLuhn(String candidate) {
        int sum = 0;
        boolean doubleDigit = false;
        for (int index = candidate.length() - 1; index >= 0; index--) {
            char character = candidate.charAt(index);
            if (Character.isDigit(character)) {
                int digit = character - '0';
                if (doubleDigit) {
                    digit *= 2;
                    if (digit > 9) {
                        digit -= 9;
                    }
                }
                sum += digit;
                doubleDigit = !doubleDigit;
            }
        }
        return sum % 10 == 0;
    }
}
