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
            String redacted = PHONE.matcher(EMAIL.matcher(value).replaceAll("[redacted email]"))
                    .replaceAll("[redacted phone]");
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
}
