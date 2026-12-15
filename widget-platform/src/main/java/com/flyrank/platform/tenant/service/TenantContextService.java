package com.flyrank.platform.tenant.service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.servlet.http.HttpSession;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.flyrank.platform.membership.TenantMembership;
import com.flyrank.platform.membership.TenantMembershipRepository;
import com.flyrank.platform.tenant.Tenant;

@Service
public class TenantContextService {

    private static final String ACTIVE_TENANT_SESSION_ATTRIBUTE = "activeTenantId";

    private final TenantMembershipRepository tenantMembershipRepository;

    public TenantContextService(TenantMembershipRepository tenantMembershipRepository) {
        this.tenantMembershipRepository = tenantMembershipRepository;
    }

    @Transactional(readOnly = true)
    public List<Tenant> getAvailableTenants(UUID userId) {
        requireUserId(userId);
        return tenantMembershipRepository.findAllByUser_Id(userId).stream()
                .map(TenantMembership::getTenant)
                .toList();
    }

    @Transactional(readOnly = true)
    public Optional<Tenant> getActiveTenant(UUID userId, HttpSession session) {
        requireUserId(userId);
        Object selectedTenantId = session.getAttribute(ACTIVE_TENANT_SESSION_ATTRIBUTE);
        if (!(selectedTenantId instanceof UUID tenantId)) {
            if (selectedTenantId != null) {
                session.removeAttribute(ACTIVE_TENANT_SESSION_ATTRIBUTE);
            }
            return Optional.empty();
        }

        return tenantMembershipRepository.findByTenant_IdAndUser_Id(tenantId, userId)
                .map(TenantMembership::getTenant)
                .or(() -> {
                    session.removeAttribute(ACTIVE_TENANT_SESSION_ATTRIBUTE);
                    return Optional.empty();
                });
    }

    @Transactional(readOnly = true)
    public void selectTenant(UUID tenantId, UUID userId, HttpSession session) {
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId must not be null");
        }
        requireUserId(userId);

        if (tenantMembershipRepository.findByTenant_IdAndUser_Id(tenantId, userId).isEmpty()) {
            throw new AccessDeniedException("User is not a member of the selected tenant");
        }
        session.setAttribute(ACTIVE_TENANT_SESSION_ATTRIBUTE, tenantId);
    }

    private void requireUserId(UUID userId) {
        if (userId == null) {
            throw new IllegalArgumentException("userId must not be null");
        }
    }
}
