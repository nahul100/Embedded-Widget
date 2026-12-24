package com.flyrank.platform.ai.usage;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AiUsageRepository extends JpaRepository<AiUsage, UUID> {

    List<AiUsage> findAllByTenant_IdAndCreatedAtGreaterThanEqual(UUID tenantId, OffsetDateTime monthStart);
}
