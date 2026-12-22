package com.flyrank.platform.widget.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.flyrank.platform.widget.Widget;
import com.flyrank.platform.widget.WidgetRepository;
import com.flyrank.platform.widget.WidgetStatus;
import com.flyrank.platform.widget.dto.PublicWidgetConfigResponse;

import tools.jackson.databind.JsonNode;

@Service
public class PublicWidgetConfigurationService {

    private static final Pattern COLOR_PATTERN = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final Pattern FIELD_NAME_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,49}$");
    private static final Set<String> FIELD_TYPES = Set.of("text", "email", "tel", "textarea", "select");
    private static final Set<String> ROOT_KEYS =
            Set.of("title", "description", "submitButtonLabel", "theme", "fields");
    private static final Set<String> THEME_KEYS = Set.of("primaryColor", "backgroundColor", "textColor");
    private static final Set<String> FIELD_KEYS =
            Set.of("name", "label", "type", "required", "placeholder", "options");

    private final WidgetRepository widgetRepository;

    public PublicWidgetConfigurationService(WidgetRepository widgetRepository) {
        this.widgetRepository = widgetRepository;
    }

    @Transactional(readOnly = true)
    public PublicWidgetConfiguration getConfiguration(UUID publicId) {
        Widget widget = widgetRepository.findByPublicIdAndStatus(publicId, WidgetStatus.ACTIVE)
                .orElseThrow(() -> new WidgetNotFoundException("Widget not found"));

        return new PublicWidgetConfiguration(
                widget.getPublicId(),
                widget.getVersion(),
                validateStoredConfiguration(widget.getConfiguration()));
    }

    public PublicWidgetConfigResponse validateStoredConfiguration(JsonNode configuration) {
        if (configuration == null || !configuration.isObject() || !hasOnlyKeys(configuration, ROOT_KEYS)) {
            throw new InvalidPublicWidgetConfigurationException();
        }

        String title = requiredText(configuration, "title", 100);
        String description = requiredText(configuration, "description", 500);
        String submitButtonLabel = requiredText(configuration, "submitButtonLabel", 60);
        JsonNode theme = requiredObject(configuration, "theme");
        if (!hasOnlyKeys(theme, THEME_KEYS)) {
            throw new InvalidPublicWidgetConfigurationException();
        }

        PublicWidgetConfigResponse.Theme safeTheme = new PublicWidgetConfigResponse.Theme(
                color(theme, "primaryColor"),
                color(theme, "backgroundColor"),
                color(theme, "textColor"));

        JsonNode fieldsNode = configuration.get("fields");
        if (fieldsNode == null || !fieldsNode.isArray() || fieldsNode.size() == 0 || fieldsNode.size() > 30) {
            throw new InvalidPublicWidgetConfigurationException();
        }

        List<PublicWidgetConfigResponse.Field> fields = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (JsonNode field : fieldsNode) {
            fields.add(projectField(field, names));
        }

        return new PublicWidgetConfigResponse(title, description, submitButtonLabel, safeTheme, List.copyOf(fields));
    }

    private PublicWidgetConfigResponse.Field projectField(JsonNode field, Set<String> names) {
        if (field == null || !field.isObject() || !hasOnlyKeys(field, FIELD_KEYS)) {
            throw new InvalidPublicWidgetConfigurationException();
        }

        String name = requiredText(field, "name", 50);
        if (!FIELD_NAME_PATTERN.matcher(name).matches() || !names.add(name)) {
            throw new InvalidPublicWidgetConfigurationException();
        }
        String label = requiredText(field, "label", 100);
        String type = requiredText(field, "type", 20);
        if (!FIELD_TYPES.contains(type)) {
            throw new InvalidPublicWidgetConfigurationException();
        }

        JsonNode requiredNode = field.get("required");
        Boolean required = requiredNode == null ? null : requiredNode.booleanValueOpt().orElse(null);
        if (required == null) {
            throw new InvalidPublicWidgetConfigurationException();
        }

        String placeholder = null;
        if (field.has("placeholder")) {
            placeholder = requiredText(field, "placeholder", 200);
        }

        List<String> options = List.of();
        if ("select".equals(type)) {
            JsonNode optionsNode = field.get("options");
            if (optionsNode == null || !optionsNode.isArray()
                    || optionsNode.size() == 0 || optionsNode.size() > 50) {
                throw new InvalidPublicWidgetConfigurationException();
            }
            List<String> safeOptions = new ArrayList<>();
            Set<String> uniqueOptions = new HashSet<>();
            for (JsonNode option : optionsNode) {
                String optionText = option.asStringOpt().orElse(null);
                if (optionText == null) {
                    throw new InvalidPublicWidgetConfigurationException();
                }
                String safeOption = safeText(optionText, 100);
                if (!uniqueOptions.add(safeOption)) {
                    throw new InvalidPublicWidgetConfigurationException();
                }
                safeOptions.add(safeOption);
            }
            options = List.copyOf(safeOptions);
        } else if (field.has("options")) {
            throw new InvalidPublicWidgetConfigurationException();
        }

        return new PublicWidgetConfigResponse.Field(
                name, label, type, required, placeholder, options);
    }

    private String color(JsonNode theme, String key) {
        String value = requiredText(theme, key, 7);
        if (!COLOR_PATTERN.matcher(value).matches()) {
            throw new InvalidPublicWidgetConfigurationException();
        }
        return value;
    }

    private JsonNode requiredObject(JsonNode parent, String key) {
        JsonNode value = parent.get(key);
        if (value == null || !value.isObject()) {
            throw new InvalidPublicWidgetConfigurationException();
        }
        return value;
    }

    private String requiredText(JsonNode parent, String key, int maxLength) {
        JsonNode value = parent.get(key);
        if (value == null) {
            throw new InvalidPublicWidgetConfigurationException();
        }
        String text = value.asStringOpt().orElse(null);
        if (text == null) {
            throw new InvalidPublicWidgetConfigurationException();
        }
        return safeText(text, maxLength);
    }

    private String safeText(String value, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw new InvalidPublicWidgetConfigurationException();
        }
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (Character.isISOControl(character) || character == '<' || character == '>') {
                throw new InvalidPublicWidgetConfigurationException();
            }
        }
        return value;
    }

    private boolean hasOnlyKeys(JsonNode object, Set<String> allowedKeys) {
        for (var property : object.properties()) {
            if (!allowedKeys.contains(property.getKey())) {
                return false;
            }
        }
        return true;
    }
}
