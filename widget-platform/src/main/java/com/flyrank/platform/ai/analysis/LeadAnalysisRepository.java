package com.flyrank.platform.ai.analysis;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LeadAnalysisRepository extends JpaRepository<LeadAnalysis, UUID> {

    Optional<LeadAnalysis> findByTenant_IdAndSubmissionId(UUID tenantId, UUID submissionId);

    List<LeadAnalysis> findAllByTenant_IdOrderByCreatedAtDesc(UUID tenantId);
}
