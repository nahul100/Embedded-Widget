package com.flyrank.platform.tenant.web;

import jakarta.servlet.http.HttpSession;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import com.flyrank.platform.auth.security.PlatformUserPrincipal;
import com.flyrank.platform.tenant.service.TenantContextService;

@Controller
public class DashboardController {

    private final TenantContextService tenantContextService;

    public DashboardController(TenantContextService tenantContextService) {
        this.tenantContextService = tenantContextService;
    }

    @GetMapping("/dashboard")
    public String dashboard(
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session,
            Model model) {
        model.addAttribute("email", principal.getUsername());
        model.addAttribute("activeTenant",
                tenantContextService.getActiveTenant(principal.getUserId(), session).orElse(null));
        model.addAttribute("availableTenants",
                tenantContextService.getAvailableTenants(principal.getUserId()));
        return "dashboard";
    }
}
