package com.flyrank.platform.widget.dto;

import com.flyrank.platform.widget.WidgetStatus;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record WidgetStatusRequest(
        @NotNull WidgetStatus status,
        @NotNull @Positive Integer version) {
}
