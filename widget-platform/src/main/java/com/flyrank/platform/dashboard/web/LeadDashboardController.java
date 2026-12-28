package com.flyrank.platform.dashboard.web;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpSession;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.springframework.http.ResponseEntity;

import com.flyrank.platform.ai.analysis.AnalysisStatus;
import com.flyrank.platform.auth.security.PlatformUserPrincipal;
import com.flyrank.platform.dashboard.leads.LeadAnalytics;
import com.flyrank.platform.dashboard.leads.LeadAnalyticsService;
import com.flyrank.platform.dashboard.leads.LeadDetails;
import com.flyrank.platform.dashboard.leads.LeadFilters;
import com.flyrank.platform.dashboard.leads.LeadManagementService;
import com.flyrank.platform.dashboard.leads.LeadNotFoundException;
import com.flyrank.platform.dashboard.leads.LeadPage;
import com.flyrank.platform.submission.SubmissionStatus;
import com.flyrank.platform.widget.service.ActiveTenantRequiredException;

@Controller
public class LeadDashboardController {

    private final LeadManagementService leadManagementService;
    private final LeadAnalyticsService leadAnalyticsService;

    public LeadDashboardController(
            LeadManagementService leadManagementService,
            LeadAnalyticsService leadAnalyticsService) {
        this.leadManagementService = leadManagementService;
        this.leadAnalyticsService = leadAnalyticsService;
    }

    @GetMapping("/dashboard/submissions")
    public String leads(
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) UUID widgetId,
            @RequestParam(required = false) LocalDate fromDate,
            @RequestParam(required = false) LocalDate toDate,
            @RequestParam(required = false) String submissionStatus,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String priority,
            @RequestParam(required = false) String analysisStatus,
            @RequestParam(defaultValue = "DESC") String sort,
            Model model) {
        LeadFilters filters = new LeadFilters(
                search, widgetId, fromDate, toDate, submissionStatus, category, priority, analysisStatus, sort)
                .normalized();
        LeadPage leadPage = leadManagementService.getLeads(
                principal.getUserId(), session, filters, cursor, size);
        addFilterOptions(principal.getUserId(), session, model);
        model.addAttribute("filters", filters);
        model.addAttribute("leadPage", leadPage);
        return "leads/list";
    }

    @GetMapping("/dashboard/submissions/export.csv")
    public ResponseEntity<StreamingResponseBody> exportLeads(
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) UUID widgetId,
            @RequestParam(required = false) LocalDate fromDate,
            @RequestParam(required = false) LocalDate toDate,
            @RequestParam(required = false) String submissionStatus,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String priority,
            @RequestParam(required = false) String analysisStatus,
            @RequestParam(defaultValue = "DESC") String sort) {
        LeadFilters filters = new LeadFilters(
                search, widgetId, fromDate, toDate, submissionStatus, category, priority, analysisStatus, sort);
        StreamingResponseBody body = leadManagementService.exportCsv(
                principal.getUserId(), session, filters);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"leads.csv\"")
                .body(body);
    }

    @GetMapping("/dashboard/submissions/{submissionId}")
    public String leadDetails(
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session,
            @PathVariable UUID submissionId,
            Model model) {
        LeadDetails lead = leadManagementService.getLead(
                principal.getUserId(), session, submissionId);
        model.addAttribute("lead", lead);
        return "leads/detail";
    }

    @GetMapping("/dashboard/analytics")
    public String analytics(
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session,
            @RequestParam(required = false) LocalDate fromDate,
            @RequestParam(required = false) LocalDate toDate,
            Model model) {
        LocalDate to = toDate == null ? LocalDate.now(ZoneOffset.UTC) : toDate;
        LocalDate from = fromDate == null ? to.minusDays(29) : fromDate;
        LeadAnalytics analytics = leadAnalyticsService.getAnalytics(
                principal.getUserId(), session, from, to);
        LeadFilters recentFilters = new LeadFilters(
                "", null, analytics.fromDate(), analytics.toDate(),
                "", "", "", "", "DESC");
        LeadPage recentLeads = leadManagementService.getLeads(
                principal.getUserId(), session, recentFilters, null, 10);
        model.addAttribute("analytics", analytics);
        model.addAttribute("recentLeads", recentLeads.leads());
        return "leads/analytics";
    }

    @ExceptionHandler(LeadNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public String leadNotFound(Model model) {
        model.addAttribute("errorMessage", "The requested lead was not found.");
        return "leads/error";
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String invalidRequest(Model model) {
        model.addAttribute("errorMessage", "The requested filters or date range are invalid.");
        return "leads/error";
    }

    @ExceptionHandler(ActiveTenantRequiredException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String activeTenantRequired(Model model) {
        model.addAttribute("errorMessage", "Select an organization from the dashboard first.");
        return "leads/error";
    }

    @ExceptionHandler(AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public String accessDenied(Model model) {
        model.addAttribute("errorMessage", "Owner or admin membership is required.");
        return "leads/error";
    }

    private void addFilterOptions(UUID userId, HttpSession session, Model model) {
        List<String> analysisStatuses = Arrays.stream(AnalysisStatus.values())
                .map(Enum::name)
                .toList();
        model.addAttribute("widgets", leadManagementService.getWidgetOptions(userId, session));
        model.addAttribute("submissionStatuses", SubmissionStatus.values());
        model.addAttribute("analysisStatuses", analysisStatuses);
    }
}
