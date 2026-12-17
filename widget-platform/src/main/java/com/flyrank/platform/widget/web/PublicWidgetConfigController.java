package com.flyrank.platform.widget.web;

import java.util.Arrays;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.flyrank.platform.widget.dto.PublicWidgetConfigResponse;
import com.flyrank.platform.widget.service.PublicWidgetConfiguration;
import com.flyrank.platform.widget.service.PublicWidgetConfigurationService;

@RestController
@RequestMapping("/public/v1/widgets")
public class PublicWidgetConfigController {

    private final PublicWidgetConfigurationService publicWidgetConfigurationService;

    public PublicWidgetConfigController(PublicWidgetConfigurationService publicWidgetConfigurationService) {
        this.publicWidgetConfigurationService = publicWidgetConfigurationService;
    }

    @GetMapping("/{publicId}/config")
    public ResponseEntity<PublicWidgetConfigResponse> getConfiguration(
            @PathVariable UUID publicId,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        PublicWidgetConfiguration configuration = publicWidgetConfigurationService.getConfiguration(publicId);
        String etag = "\"" + configuration.publicId() + "-v" + configuration.version() + "\"";
        CacheControl cacheControl = CacheControl.maxAge(5, java.util.concurrent.TimeUnit.SECONDS)
                .cachePublic()
                .mustRevalidate();

        if (matchesEtag(ifNoneMatch, etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .eTag(etag)
                    .cacheControl(cacheControl)
                    .build();
        }

        return ResponseEntity.ok()
                .eTag(etag)
                .cacheControl(cacheControl)
                .body(configuration.response());
    }

    private boolean matchesEtag(String ifNoneMatch, String etag) {
        if (ifNoneMatch == null || ifNoneMatch.isBlank()) {
            return false;
        }
        return Arrays.stream(ifNoneMatch.split(","))
                .map(String::trim)
                .anyMatch(candidate -> "*".equals(candidate)
                        || etag.equals(candidate)
                        || etag.equals(candidate.replaceFirst("^W/", "")));
    }
}
