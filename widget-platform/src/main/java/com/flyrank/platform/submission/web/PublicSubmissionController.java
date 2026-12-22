package com.flyrank.platform.submission.web;

import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotNull;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.flyrank.platform.submission.dto.SubmissionResponse;
import com.flyrank.platform.submission.service.SubmissionResult;
import com.flyrank.platform.submission.service.SubmissionService;

import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/public/v1/widgets")
public class PublicSubmissionController {

    private final SubmissionService submissionService;

    public PublicSubmissionController(SubmissionService submissionService) {
        this.submissionService = submissionService;
    }

    @PostMapping("/{publicId}/submissions")
    public ResponseEntity<SubmissionResponse> submit(
            @PathVariable UUID publicId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody @NotNull JsonNode payload,
            HttpServletRequest request) {
        SubmissionResult result = submissionService.submit(
                publicId, idempotencyKey, payload, request.getRemoteAddr());
        return ResponseEntity
                .status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(SubmissionResponse.from(result.submission()));
    }
}
