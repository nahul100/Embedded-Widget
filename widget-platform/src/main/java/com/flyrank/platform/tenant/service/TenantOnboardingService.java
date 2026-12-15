package com.flyrank.platform.tenant.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.flyrank.platform.membership.MembershipRole;
import com.flyrank.platform.membership.service.TenantMembershipService;
import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.user.PlatformUser;

@Service
public class TenantOnboardingService {

    private final TenantService tenantService;
    private final TenantMembershipService tenantMembershipService;

    public TenantOnboardingService(
            TenantService tenantService,
            TenantMembershipService tenantMembershipService) {
        this.tenantService = tenantService;
        this.tenantMembershipService = tenantMembershipService;
    }

    @Transactional
    public Tenant createOrganization(PlatformUser owner, String name, String slug) {
        if (owner == null || owner.getId() == null) {
            throw new IllegalArgumentException("owner must be persisted");
        }

        Tenant tenant = tenantService.createTenant(name, slug);
        tenantMembershipService.addMember(tenant, owner, MembershipRole.OWNER);
        return tenant;
    }
}
