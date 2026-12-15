package com.flyrank.platform.membership.service;

import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.flyrank.platform.membership.MembershipRole;
import com.flyrank.platform.membership.TenantMembership;
import com.flyrank.platform.membership.TenantMembershipRepository;
import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.user.PlatformUser;

@Service
public class TenantMembershipService {

    private static final String MEMBERSHIP_UNIQUE_CONSTRAINT = "tenant_memberships_tenant_user_uq";

    private final TenantMembershipRepository tenantMembershipRepository;

    public TenantMembershipService(TenantMembershipRepository tenantMembershipRepository) {
        this.tenantMembershipRepository = tenantMembershipRepository;
    }

    @Transactional
    public TenantMembership addMember(Tenant tenant, PlatformUser user, MembershipRole role) {
        if (tenant == null || tenant.getId() == null) {
            throw new IllegalArgumentException("tenant must be persisted");
        }
        if (user == null || user.getId() == null) {
            throw new IllegalArgumentException("user must be persisted");
        }
        if (role == null) {
            throw new IllegalArgumentException("role must not be null");
        }

        UUID tenantId = tenant.getId();
        UUID userId = user.getId();
        if (tenantMembershipRepository.existsByTenant_IdAndUser_Id(tenantId, userId)) {
            throw new ConflictException("User is already a member of this tenant");
        }

        TenantMembership membership = new TenantMembership(tenant, user);
        membership.setRole(role);
        try {
            return tenantMembershipRepository.saveAndFlush(membership);
        } catch (DataIntegrityViolationException exception) {
            if (isMembershipUniqueConstraintViolation(exception)) {
                throw new ConflictException("User is already a member of this tenant", exception);
            }
            throw exception;
        }
    }

    @Transactional(readOnly = true)
    public TenantMembership getMembership(UUID tenantId, UUID userId) {
        return tenantMembershipRepository.findByTenant_IdAndUser_Id(tenantId, userId)
                .orElseThrow(() -> new NotFoundException(
                        "Membership not found for tenant " + tenantId + " and user " + userId));
    }

    @Transactional(readOnly = true)
    public boolean isMember(UUID tenantId, UUID userId) {
        return tenantMembershipRepository.existsByTenant_IdAndUser_Id(tenantId, userId);
    }

    private boolean isMembershipUniqueConstraintViolation(DataIntegrityViolationException exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation) {
                return "23505".equals(violation.getSQLException().getSQLState())
                        && MEMBERSHIP_UNIQUE_CONSTRAINT.equals(violation.getConstraintName());
            }
            cause = cause.getCause();
        }
        return false;
    }
}
