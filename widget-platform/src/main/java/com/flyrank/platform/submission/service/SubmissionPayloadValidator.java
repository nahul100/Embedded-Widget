package com.flyrank.platform.submission.service;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.flyrank.platform.widget.Widget;
import com.flyrank.platform.widget.dto.PublicWidgetConfigResponse;
import com.flyrank.platform.widget.service.PublicWidgetConfigurationService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class SubmissionPayloadValidator {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final int DEFAULT_VALUE_MAX_LENGTH = 1000;
    private static final int TEXTAREA_MAX_LENGTH = 5000;

    private final PublicWidgetConfigurationService configurationService;
    private final ObjectMapper objectMapper;

    public SubmissionPayloadValidator(
            PublicWidgetConfigurationService configurationService,
            ObjectMapper objectMapper) {
        this.configurationService = configurationService;
        this.objectMapper = objectMapper;
    }

    public JsonNode validate(Widget widget, JsonNode submittedPayload) {
        if (submittedPayload == null || !submittedPayload.isObject()) {
            throw new SubmissionValidationException("Submission data must be a JSON object");
        }

        PublicWidgetConfigResponse configuration =
                configurationService.validateStoredConfiguration(widget.getConfiguration());
        Map<String, PublicWidgetConfigResponse.Field> configuredFields = new HashMap<>();
        for (PublicWidgetConfigResponse.Field field : configuration.fields()) {
            configuredFields.put(field.name(), field);
        }

        for (var property : submittedPayload.properties()) {
            if (!configuredFields.containsKey(property.getKey()) && !"_honeypot".equals(property.getKey())) {
                throw new SubmissionValidationException("Submission contains an unsupported field");
            }
        }

        var normalizedPayload = objectMapper.createObjectNode();
        for (PublicWidgetConfigResponse.Field field : configuration.fields()) {
            JsonNode submittedValue = submittedPayload.get(field.name());
            if (submittedValue == null) {
                if (field.required()) {
                    throw new SubmissionValidationException("A required field is missing");
                }
                continue;
            }

            String value = submittedValue.asStringOpt().orElse(null);
            if (value == null) {
                throw new SubmissionValidationException("Field values must be strings");
            }
            String normalizedValue = value.strip();
            if (field.required() && normalizedValue.isEmpty()) {
                throw new SubmissionValidationException("A required field is empty");
            }
            if (normalizedValue.length() > maxLength(field.type())) {
                throw new SubmissionValidationException("A field value is too long");
            }
            if ("email".equals(field.type()) && !normalizedValue.isEmpty()
                    && (normalizedValue.length() > 320 || !EMAIL_PATTERN.matcher(normalizedValue).matches())) {
                throw new SubmissionValidationException("Email address is invalid");
            }
            if ("select".equals(field.type()) && !field.options().contains(normalizedValue)) {
                throw new SubmissionValidationException("A selected option is invalid");
            }
            normalizedPayload.put(field.name(), normalizedValue);
        }

        return normalizedPayload;
    }

    private int maxLength(String type) {
        return "textarea".equals(type) ? TEXTAREA_MAX_LENGTH : DEFAULT_VALUE_MAX_LENGTH;
    }
}
