package com.flyrank.platform.widget.web;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.flyrank.platform.widget.service.InvalidPublicWidgetConfigurationException;
import com.flyrank.platform.widget.service.WidgetNotFoundException;

@RestControllerAdvice(assignableTypes = PublicWidgetConfigController.class)
public class PublicWidgetConfigExceptionHandler {

    @ExceptionHandler(WidgetNotFoundException.class)
    public ResponseEntity<Void> handleNotFound(WidgetNotFoundException exception) {
        return ResponseEntity.notFound()
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .build();
    }

    @ExceptionHandler(InvalidPublicWidgetConfigurationException.class)
    public ResponseEntity<Map<String, String>> handleInvalidConfiguration(
            InvalidPublicWidgetConfigurationException exception) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .body(Map.of("error", "Widget configuration is unavailable"));
    }
}
