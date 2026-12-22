package com.flyrank.platform.submission;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SubmissionRepository extends JpaRepository<Submission, UUID> {

    Optional<Submission> findByTenant_IdAndWidget_IdAndIdempotencyKey(
            UUID tenantId, UUID widgetId, String idempotencyKey);

    Optional<Submission> findByTenant_IdAndId(UUID tenantId, UUID submissionId);
}
