package com.flyrank.platform.tenant.web;

import java.util.UUID;

import jakarta.servlet.http.HttpSession;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.flyrank.platform.auth.security.PlatformUserPrincipal;
import com.flyrank.platform.tenant.service.TenantContextService;

@Controller
public class TenantSelectionController {

    private final TenantContextService tenantContextService;

    public TenantSelectionController(TenantContextService tenantContextService) {
        this.tenantContextService = tenantContextService;
    }

    @PostMapping("/tenant/select")
    public String selectTenant(
            @RequestParam UUID tenantId,
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session) {
        tenantContextService.selectTenant(tenantId, principal.getUserId(), session);
        return "redirect:/dashboard";
    }
}
