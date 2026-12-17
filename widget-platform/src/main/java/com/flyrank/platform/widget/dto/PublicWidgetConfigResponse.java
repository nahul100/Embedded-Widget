package com.flyrank.platform.widget.dto;

import java.util.List;

public record PublicWidgetConfigResponse(
        String title,
        String description,
        String submitButtonLabel,
        Theme theme,
        List<Field> fields) {

    public record Theme(
            String primaryColor,
            String backgroundColor,
            String textColor) {
    }

    public record Field(
            String name,
            String label,
            String type,
            boolean required,
            String placeholder,
            List<String> options) {
    }
}
