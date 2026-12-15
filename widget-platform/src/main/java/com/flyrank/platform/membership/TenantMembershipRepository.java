package com.flyrank.platform.membership;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TenantMembershipRepository extends JpaRepository<TenantMembership, UUID> {

    Optional<TenantMembership> findByTenant_IdAndUser_Id(UUID tenantId, UUID userId);

    boolean existsByTenant_IdAndUser_Id(UUID tenantId, UUID userId);
}
