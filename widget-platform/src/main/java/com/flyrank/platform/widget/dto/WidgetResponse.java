package com.flyrank.platform.widget.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.flyrank.platform.widget.Widget;
import com.flyrank.platform.widget.WidgetStatus;

import tools.jackson.databind.JsonNode;

public record WidgetResponse(
        UUID id,
        UUID publicId,
        String name,
        String slug,
        JsonNode configuration,
        WidgetStatus status,
        int version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {

    public static WidgetResponse from(Widget widget) {
        return new WidgetResponse(
                widget.getId(),
                widget.getPublicId(),
                widget.getName(),
                widget.getSlug(),
                widget.getConfiguration().deepCopy(),
                widget.getStatus(),
                widget.getVersion(),
                widget.getCreatedAt(),
                widget.getUpdatedAt());
    }
}
