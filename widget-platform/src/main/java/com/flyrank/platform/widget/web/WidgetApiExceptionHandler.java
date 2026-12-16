package com.flyrank.platform.widget.web;

import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.http.converter.HttpMessageNotReadableException;

import com.flyrank.platform.widget.service.ActiveTenantRequiredException;
import com.flyrank.platform.widget.service.WidgetConflictException;
import com.flyrank.platform.widget.service.WidgetNotFoundException;

@RestControllerAdvice(assignableTypes = WidgetApiController.class)
public class WidgetApiExceptionHandler {

    @ExceptionHandler(WidgetNotFoundException.class)
    public ResponseEntity<Map<String, String>> handleNotFound(WidgetNotFoundException exception) {
        return error(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    @ExceptionHandler({WidgetConflictException.class, ObjectOptimisticLockingFailureException.class})
    public ResponseEntity<Map<String, String>> handleConflict(RuntimeException exception) {
        return error(HttpStatus.CONFLICT, exception instanceof WidgetConflictException
                ? exception.getMessage()
                : "Widget was changed by another request; reload and try again");
    }

    @ExceptionHandler(ActiveTenantRequiredException.class)
    public ResponseEntity<Map<String, String>> handleMissingTenant(ActiveTenantRequiredException exception) {
        return error(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, String>> handleAccessDenied(AccessDeniedException exception) {
        return error(HttpStatus.FORBIDDEN, "You do not have permission to manage widgets");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleInvalidInput(IllegalArgumentException exception) {
        return error(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException exception) {
        Map<String, String> fields = exception.getBindingResult().getFieldErrors().stream()
                .collect(Collectors.toMap(
                        error -> error.getField(),
                        error -> error.getDefaultMessage() == null ? "Invalid value" : error.getDefaultMessage(),
                        (first, ignored) -> first));
        if (!exception.getBindingResult().getGlobalErrors().isEmpty()) {
            fields.put("_request", exception.getBindingResult().getGlobalErrors().get(0).getDefaultMessage());
        }
        return ResponseEntity.badRequest().body(Map.of(
                "error", "Validation failed",
                "fields", fields));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> handleUnreadableBody(HttpMessageNotReadableException exception) {
        return error(HttpStatus.BAD_REQUEST, "Request body is invalid");
    }

    private ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }
}
