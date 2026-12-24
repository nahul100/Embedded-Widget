package com.flyrank.platform.ai.analysis;

import java.util.Set;

import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;

@Component
public class AnalysisResultValidator {

    private static final Set<String> REQUIRED_KEYS = Set.of("category", "intent", "summary", "priority");
    private static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH");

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
        requireText(result.get("category"), 80, "category");
        requireText(result.get("intent"), 80, "intent");
        requireText(result.get("summary"), 1000, "summary");
        String priority = requireText(result.get("priority"), 10, "priority");
        if (!PRIORITIES.contains(priority)) {
            throw new IllegalArgumentException("AI analysis priority is invalid");
        }
        return result.deepCopy();
    }

    private String requireText(JsonNode value, int maxLength, String field) {
        String text = value == null ? null : value.asStringOpt().orElse(null);
        if (text == null || text.isBlank() || text.length() > maxLength) {
            throw new IllegalArgumentException("AI analysis " + field + " is invalid");
        }
        return text.strip();
    }
}
