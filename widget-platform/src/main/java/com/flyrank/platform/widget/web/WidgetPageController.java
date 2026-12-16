package com.flyrank.platform.widget.web;

import java.io.IOException;
import java.util.UUID;

import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.flyrank.platform.auth.security.PlatformUserPrincipal;
import com.flyrank.platform.widget.Widget;
import com.flyrank.platform.widget.WidgetStatus;
import com.flyrank.platform.widget.dto.WidgetForm;
import com.flyrank.platform.widget.dto.WidgetResponse;
import com.flyrank.platform.widget.service.ActiveTenantRequiredException;
import com.flyrank.platform.widget.service.WidgetConflictException;
import com.flyrank.platform.widget.service.WidgetNotFoundException;
import com.flyrank.platform.widget.service.WidgetService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Controller
public class WidgetPageController {

    private final WidgetService widgetService;
    private final ObjectMapper objectMapper;

    public WidgetPageController(WidgetService widgetService, ObjectMapper objectMapper) {
        this.widgetService = widgetService;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/dashboard/widgets")
    public String listWidgets(
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session,
            Model model) {
        model.addAttribute("widgets", widgetService.getAllWidgets(principal.getUserId(), session).stream()
                .map(WidgetResponse::from)
                .toList());
        return "widgets/list";
    }

    @GetMapping("/dashboard/widgets/new")
    public String newWidget(Model model) {
        model.addAttribute("widgetForm", new WidgetForm());
        model.addAttribute("editing", false);
        return "widgets/form";
    }

    @PostMapping("/dashboard/widgets")
    public String createWidget(
            @Valid @ModelAttribute("widgetForm") WidgetForm form,
            BindingResult bindingResult,
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session,
            Model model,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("editing", false);
            return "widgets/form";
        }

        JsonNode configuration;
        try {
            configuration = readConfiguration(form.getConfigurationJson());
        } catch (IOException | IllegalArgumentException exception) {
            model.addAttribute("editing", false);
            model.addAttribute("formError", "Configuration must be valid JSON with an object at the top level.");
            return "widgets/form";
        }

        try {
            widgetService.createWidget(
                    principal.getUserId(), session, form.getName(), form.getSlug(), configuration);
        } catch (WidgetConflictException | IllegalArgumentException exception) {
            model.addAttribute("editing", false);
            model.addAttribute("formError", exception.getMessage());
            return "widgets/form";
        }
        redirectAttributes.addFlashAttribute("successMessage", "Widget created.");
        return "redirect:/dashboard/widgets";
    }

    @GetMapping("/dashboard/widgets/{id}/edit")
    public String editWidget(
            @PathVariable UUID id,
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session,
            Model model) {
        Widget widget = widgetService.getWidget(principal.getUserId(), session, id);
        WidgetForm form = new WidgetForm();
        form.setName(widget.getName());
        form.setSlug(widget.getSlug());
        form.setConfigurationJson(widget.getConfiguration().toPrettyString());
        form.setVersion(widget.getVersion());
        model.addAttribute("widgetForm", form);
        model.addAttribute("widgetId", widget.getId());
        model.addAttribute("editing", true);
        return "widgets/form";
    }

    @PostMapping("/dashboard/widgets/{id}")
    public String updateWidget(
            @PathVariable UUID id,
            @Valid @ModelAttribute("widgetForm") WidgetForm form,
            BindingResult bindingResult,
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session,
            Model model,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("editing", true);
            model.addAttribute("widgetId", id);
            return "widgets/form";
        }
        if (form.getVersion() == null || form.getVersion() < 1) {
            model.addAttribute("editing", true);
            model.addAttribute("widgetId", id);
            model.addAttribute("formError", "Widget version is required. Reload the page and try again.");
            return "widgets/form";
        }

        JsonNode configuration;
        try {
            configuration = readConfiguration(form.getConfigurationJson());
        } catch (IOException | IllegalArgumentException exception) {
            model.addAttribute("editing", true);
            model.addAttribute("widgetId", id);
            model.addAttribute("formError", "Configuration must be valid JSON with an object at the top level.");
            return "widgets/form";
        }

        try {
            widgetService.updateWidget(
                    principal.getUserId(),
                    session,
                    id,
                    form.getName(),
                    form.getSlug(),
                    configuration,
                    form.getVersion());
        } catch (WidgetConflictException | IllegalArgumentException exception) {
            model.addAttribute("editing", true);
            model.addAttribute("widgetId", id);
            model.addAttribute("formError", exception.getMessage());
            return "widgets/form";
        }
        redirectAttributes.addFlashAttribute("successMessage", "Widget updated.");
        return "redirect:/dashboard/widgets";
    }

    @PostMapping("/dashboard/widgets/{id}/status")
    public String changeStatus(
            @PathVariable UUID id,
            @RequestParam WidgetStatus status,
            @RequestParam Integer version,
            @AuthenticationPrincipal PlatformUserPrincipal principal,
            HttpSession session,
            RedirectAttributes redirectAttributes) {
        widgetService.changeWidgetStatus(principal.getUserId(), session, id, status, version);
        redirectAttributes.addFlashAttribute("successMessage", "Widget status updated.");
        return "redirect:/dashboard/widgets";
    }

    @ExceptionHandler(ActiveTenantRequiredException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String activeTenantRequired(Model model) {
        model.addAttribute("errorMessage", "Select an organization from the dashboard before managing widgets.");
        return "widgets/error";
    }

    @ExceptionHandler(AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public String accessDenied(Model model) {
        model.addAttribute("errorMessage", "You need an owner or admin role to manage widgets.");
        return "widgets/error";
    }

    @ExceptionHandler(WidgetNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public String widgetNotFound(Model model) {
        model.addAttribute("errorMessage", "Widget not found in the active organization.");
        return "widgets/error";
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String widgetChanged(Model model) {
        model.addAttribute("errorMessage", "This widget changed in another request. Reload and try again.");
        return "widgets/error";
    }

    private JsonNode readConfiguration(String configurationJson) throws IOException {
        JsonNode configuration = objectMapper.readTree(configurationJson);
        if (configuration == null || !configuration.isObject()) {
            throw new IllegalArgumentException("Configuration must be a JSON object.");
        }
        return configuration;
    }
}
