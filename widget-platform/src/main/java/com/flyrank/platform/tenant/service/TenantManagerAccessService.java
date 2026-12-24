package com.flyrank.platform.tenant.service;

import java.util.UUID;

import jakarta.servlet.http.HttpSession;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import com.flyrank.platform.membership.MembershipRole;
import com.flyrank.platform.membership.TenantMembershipRepository;
import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.widget.service.ActiveTenantRequiredException;

@Service
public class TenantManagerAccessService {

    private final TenantContextService tenantContextService;
    private final TenantMembershipRepository membershipRepository;

    public TenantManagerAccessService(
            TenantContextService tenantContextService,
            TenantMembershipRepository membershipRepository) {
        this.tenantContextService = tenantContextService;
        this.membershipRepository = membershipRepository;
    }

    public Tenant requireOwnerOrAdmin(UUID userId, HttpSession session) {
        if (userId == null) {
            throw new AccessDeniedException("Authenticated user is required");
        }
        Tenant tenant = tenantContextService.getActiveTenant(userId, session)
                .orElseThrow(ActiveTenantRequiredException::new);
        MembershipRole role = membershipRepository.findByTenant_IdAndUser_Id(tenant.getId(), userId)
                .map(membership -> membership.getRole())
                .orElseThrow(() -> new AccessDeniedException("User is not a member of the active organization"));
        if (role != MembershipRole.OWNER && role != MembershipRole.ADMIN) {
            throw new AccessDeniedException("Owner or admin membership is required");
        }
        return tenant;
    }
}
