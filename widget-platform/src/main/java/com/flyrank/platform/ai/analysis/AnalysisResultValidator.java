package com.flyrank.platform.ai.analysis;

import java.util.Set;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@Component
public class AnalysisResultValidator {

    private static final Set<String> REQUIRED_KEYS = Set.of("category", "intent", "summary", "priority");
    private static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH");
    private static final Pattern UNICODE_WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern HTML_MARKUP =
            Pattern.compile("<\\s*/?\\s*[a-zA-Z][^>]*>", Pattern.CASE_INSENSITIVE);
    private static final int CATEGORY_MAX_LENGTH = 80;
    private static final int INTENT_MAX_LENGTH = 80;
    private static final int SUMMARY_MAX_LENGTH = 1000;

    public JsonNode validate(JsonNode result) {
        if (result == null || !result.isObject()) {
            throw new IllegalArgumentException("AI analysis result must be a JSON object");
        }
        for (var property : result.properties()) {
            if (!REQUIRED_KEYS.contains(property.getKey())) {
                throw new IllegalArgumentException("AI analysis result contains an unsupported field");
            }
        }
        if (result.size() != REQUIRED_KEYS.size()) {
            throw new IllegalArgumentException("AI analysis result is missing required fields");
        }
        ObjectNode normalized = (ObjectNode) result.deepCopy();
        normalized.set("category",
                normalized.textNode(normalizeText(
                        requiredText(result.get("category"), CATEGORY_MAX_LENGTH, "category"))));
        normalized.set("intent",
                normalized.textNode(normalizeText(
                        requiredText(result.get("intent"), INTENT_MAX_LENGTH, "intent"))));
        normalized.set("summary",
                normalized.textNode(normalizeText(
                        requiredText(result.get("summary"), SUMMARY_MAX_LENGTH, "summary"))));
        String priority = normalizeText(
                requireText(result.get("priority"), 10, "priority"))
                .toUpperCase(Locale.ROOT);
        if (!PRIORITIES.contains(priority)) {
            throw new IllegalArgumentException("AI analysis priority is invalid");
        }
        normalized.put("priority", priority.toUpperCase(Locale.ROOT));
        return normalized;
    }

    private String requireText(JsonNode value, int maxLength, String field) {
        String text = value == null ? null : value.asStringOpt().orElse(null);
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("AI analysis " + field + " is invalid");
        }
        if (text.codePointCount(0, text.length()) > maxLength) {
            throw new IllegalArgumentException("AI analysis " + field + " is too long");
        }
        return text;
    }

    private String requiredText(JsonNode value, int maxLength, String field) {
        String text = requireText(value, maxLength, field);
        String normalized = normalizeText(text);
        if (normalized.codePointCount(0, normalized.length()) > maxLength) {
            throw new IllegalArgumentException("AI analysis " + field + " is too long");
        }
        return normalized;
    }

    private String normalizeText(String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFC).strip();
        normalized = UNICODE_WHITESPACE.matcher(normalized).replaceAll(" ");
        if (containsUnexpectedControlCharacter(normalized)) {
            throw new IllegalArgumentException("AI analysis text contains unsupported control characters");
        }
        if (HTML_MARKUP.matcher(normalized).find()) {
            throw new IllegalArgumentException("AI analysis text contains unsupported HTML markup");
        }
        return normalized;
    }

    private boolean containsUnexpectedControlCharacter(String text) {
        for (int index = 0; index < text.length();) {
            int codePoint = text.codePointAt(index);
            int type = Character.getType(codePoint);
            if (type == Character.CONTROL
                    || type == Character.FORMAT
                    || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR
                    || type == Character.SURROGATE
                    || type == Character.UNASSIGNED) {
                return true;
            }
            index += Character.charCount(codePoint);
        }
        return false;
    }
}
