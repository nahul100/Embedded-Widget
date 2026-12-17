package com.flyrank.platform.widget.service;

import java.util.UUID;

import com.flyrank.platform.widget.dto.PublicWidgetConfigResponse;

public record PublicWidgetConfiguration(
        UUID publicId,
        int version,
        PublicWidgetConfigResponse response) {
}
