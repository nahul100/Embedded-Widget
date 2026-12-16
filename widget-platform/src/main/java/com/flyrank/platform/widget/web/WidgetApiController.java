package com.flyrank.platform.widget.web;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.flyrank.platform.auth.security.PlatformUserPrincipal;
import com.flyrank.platform.widget.Widget;
import com.flyrank.platform.widget.dto.WidgetCreateRequest;
import com.flyrank.platform.widget.dto.WidgetResponse;
import com.flyrank.platform.widget.dto.WidgetStatusRequest;
import com.flyrank.platform.widget.dto.WidgetUpdateRequest;
import com.flyrank.platform.widget.service.WidgetService;

@RestController
@RequestMapping("/api/v1/widgets")
public class WidgetApiController {

    private final WidgetService widgetService;

    public WidgetApiController(WidgetService widgetService) {
        this.widgetService = widgetService;
    }

    @GetMapping
    public List<WidgetResponse> getAllWidgets(
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session) {
        return widgetService.getAllWidgets(principal.getUserId(), session).stream()
                .map(WidgetResponse::from)
                .toList();
    }

    @PostMapping
    public ResponseEntity<WidgetResponse> createWidget(
            @Valid @RequestBody WidgetCreateRequest request,
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session) {
        Widget widget = widgetService.createWidget(
                principal.getUserId(),
                session,
                request.getName(),
                request.getSlug(),
                request.getConfiguration());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(widget.getId())
                .toUri();
        return ResponseEntity.created(location).body(WidgetResponse.from(widget));
    }

    @GetMapping("/{id}")
    public WidgetResponse getWidget(
            @PathVariable UUID id,
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session) {
        return WidgetResponse.from(widgetService.getWidget(principal.getUserId(), session, id));
    }

    @PutMapping("/{id}")
    public WidgetResponse updateWidget(
            @PathVariable UUID id,
            @Valid @RequestBody WidgetUpdateRequest request,
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session) {
        return WidgetResponse.from(widgetService.updateWidget(
                principal.getUserId(),
                session,
                id,
                request.getName(),
                request.getSlug(),
                request.getConfiguration(),
                request.getVersion()));
    }

    @PatchMapping("/{id}/status")
    public WidgetResponse changeWidgetStatus(
            @PathVariable UUID id,
            @Valid @RequestBody WidgetStatusRequest request,
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session) {
        return WidgetResponse.from(widgetService.changeWidgetStatus(
                principal.getUserId(),
                session,
                id,
                request.status(),
                request.version()));
    }
}
