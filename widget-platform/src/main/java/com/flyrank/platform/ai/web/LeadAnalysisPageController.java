package com.flyrank.platform.ai.web;

import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.flyrank.platform.ai.analysis.SubmissionAnalysisDashboardService;
import com.flyrank.platform.ai.settings.TenantAiSettingsForm;
import com.flyrank.platform.ai.settings.TenantAiSettingsService;
import com.flyrank.platform.auth.security.PlatformUserPrincipal;
import com.flyrank.platform.widget.service.ActiveTenantRequiredException;

@Controller
public class LeadAnalysisPageController {

    private final SubmissionAnalysisDashboardService dashboardService;
    private final TenantAiSettingsService settingsService;

    public LeadAnalysisPageController(
            SubmissionAnalysisDashboardService dashboardService,
            TenantAiSettingsService settingsService) {
        this.dashboardService = dashboardService;
        this.settingsService = settingsService;
    }

    @GetMapping("/dashboard/submissions")
    public String submissions(
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session,
            Model model) {
        model.addAttribute("submissions",
                dashboardService.getSubmissions(principal.getUserId(), session));
        return "submissions/list";
    }

    @GetMapping("/dashboard/ai-settings")
    public String aiSettings(
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session,
            Model model) {
        var settings = settingsService.getSettings(principal.getUserId(), session);
        model.addAttribute("settingsForm",
                toForm(settings.enabled(), settings.monthlyBudgetUsd(), settings.privacyDisclosureAccepted()));
        return "ai/settings";
    }

    @PostMapping("/dashboard/ai-settings")
    public String updateAiSettings(
            @Valid @ModelAttribute("settingsForm") TenantAiSettingsForm form,
            BindingResult bindingResult,
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session,
            Model model,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            return "ai/settings";
        }
        try {
            settingsService.updateSettings(
                    principal.getUserId(),
                    session,
                    form.isEnabled(),
                    form.getMonthlyBudgetUsd(),
                    form.isPrivacyDisclosureAccepted());
        } catch (IllegalArgumentException exception) {
            model.addAttribute("formError", "Enter a valid non-negative monthly budget.");
            return "ai/settings";
        }
        redirectAttributes.addFlashAttribute("successMessage", "AI settings updated.");
        return "redirect:/dashboard/ai-settings";
    }

    @ExceptionHandler(ActiveTenantRequiredException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String activeTenantRequired(Model model) {
        model.addAttribute("errorMessage", "Select an organization from the dashboard first.");
        return "widgets/error";
    }

    @ExceptionHandler(AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public String accessDenied(Model model) {
        model.addAttribute("errorMessage", "Owner or admin membership is required.");
        return "widgets/error";
    }

    private TenantAiSettingsForm toForm(
            boolean enabled,
            java.math.BigDecimal monthlyBudgetUsd,
            boolean privacyDisclosureAccepted) {
        TenantAiSettingsForm form = new TenantAiSettingsForm();
        form.setEnabled(enabled);
        form.setMonthlyBudgetUsd(monthlyBudgetUsd);
        form.setPrivacyDisclosureAccepted(privacyDisclosureAccepted);
        return form;
    }
}
