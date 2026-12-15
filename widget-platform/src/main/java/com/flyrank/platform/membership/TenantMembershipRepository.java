package com.flyrank.platform.membership;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TenantMembershipRepository extends JpaRepository<TenantMembership, UUID> {

    @EntityGraph(attributePaths = "tenant")
    Optional<TenantMembership> findByTenant_IdAndUser_Id(UUID tenantId, UUID userId);

    boolean existsByTenant_IdAndUser_Id(UUID tenantId, UUID userId);

    @EntityGraph(attributePaths = "tenant")
    List<TenantMembership> findAllByUser_Id(UUID userId);
}
