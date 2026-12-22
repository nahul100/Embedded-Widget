package com.flyrank.platform.submission.web;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.flyrank.platform.submission.service.SpamSubmissionException;
import com.flyrank.platform.submission.service.SubmissionConflictException;
import com.flyrank.platform.submission.service.SubmissionNotFoundException;
import com.flyrank.platform.submission.service.SubmissionRateLimitExceededException;
import com.flyrank.platform.submission.service.SubmissionValidationException;
import com.flyrank.platform.widget.service.InvalidPublicWidgetConfigurationException;

@RestControllerAdvice(assignableTypes = PublicSubmissionController.class)
public class PublicSubmissionExceptionHandler {

    @ExceptionHandler(SubmissionNotFoundException.class)
    public ResponseEntity<Void> handleNotFound(SubmissionNotFoundException exception) {
        return ResponseEntity.notFound().build();
    }

    @ExceptionHandler(SubmissionConflictException.class)
    public ResponseEntity<Map<String, String>> handleConflict(SubmissionConflictException exception) {
        return error(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(SubmissionValidationException.class)
    public ResponseEntity<Map<String, String>> handleValidation(SubmissionValidationException exception) {
        return error(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(SubmissionRateLimitExceededException.class)
    public ResponseEntity<Map<String, String>> handleRateLimit(SubmissionRateLimitExceededException exception) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", "60")
                .body(Map.of("error", exception.getMessage()));
    }

    @ExceptionHandler(SpamSubmissionException.class)
    public ResponseEntity<Void> handleSpam(SpamSubmissionException exception) {
        return ResponseEntity.accepted().build();
    }

    @ExceptionHandler(InvalidPublicWidgetConfigurationException.class)
    public ResponseEntity<Map<String, String>> handleInvalidStoredConfiguration(
            InvalidPublicWidgetConfigurationException exception) {
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "Widget configuration is unavailable");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> handleUnreadableBody(HttpMessageNotReadableException exception) {
        return error(HttpStatus.BAD_REQUEST, "Submission data must be valid JSON");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleUnexpectedError(Exception exception) {
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "Submission could not be processed");
    }

    private ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }
}
