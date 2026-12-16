package com.flyrank.platform.widget.service;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import jakarta.servlet.http.HttpSession;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.flyrank.platform.membership.MembershipRole;
import com.flyrank.platform.membership.TenantMembership;
import com.flyrank.platform.membership.TenantMembershipRepository;
import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.tenant.service.TenantContextService;
import com.flyrank.platform.widget.Widget;
import com.flyrank.platform.widget.WidgetRepository;
import com.flyrank.platform.widget.WidgetStatus;

import tools.jackson.databind.JsonNode;

@Service
public class WidgetService {

    private static final String WIDGET_SLUG_CONSTRAINT = "widgets_tenant_slug_uq";

    private final WidgetRepository widgetRepository;
    private final TenantMembershipRepository tenantMembershipRepository;
    private final TenantContextService tenantContextService;

    public WidgetService(
            WidgetRepository widgetRepository,
            TenantMembershipRepository tenantMembershipRepository,
            TenantContextService tenantContextService) {
        this.widgetRepository = widgetRepository;
        this.tenantMembershipRepository = tenantMembershipRepository;
        this.tenantContextService = tenantContextService;
    }

    @Transactional
    public Widget createWidget(
            UUID userId,
            HttpSession session,
            String name,
            String slug,
            JsonNode configuration) {
        Tenant tenant = resolveManagementTenant(userId, session);
        String normalizedName = normalizeName(name);
        String normalizedSlug = normalizeSlug(slug);
        validateConfiguration(configuration);

        if (widgetRepository.existsByTenant_IdAndSlug(tenant.getId(), normalizedSlug)) {
            throw new WidgetConflictException("A widget with this slug already exists in the organization");
        }

        try {
            return widgetRepository.saveAndFlush(
                    new Widget(tenant, normalizedName, normalizedSlug, configuration));
        } catch (DataIntegrityViolationException exception) {
            if (isSlugConstraintViolation(exception)) {
                throw new WidgetConflictException(
                        "A widget with this slug already exists in the organization", exception);
            }
            throw exception;
        }
    }

    @Transactional(readOnly = true)
    public Widget getWidget(UUID userId, HttpSession session, UUID widgetId) {
        Tenant tenant = resolveManagementTenant(userId, session);
        return findScopedWidget(tenant, widgetId);
    }

    @Transactional(readOnly = true)
    public List<Widget> getAllWidgets(UUID userId, HttpSession session) {
        Tenant tenant = resolveManagementTenant(userId, session);
        return widgetRepository.findAllByTenant_IdOrderByCreatedAtDesc(tenant.getId());
    }

    @Transactional
    public Widget updateWidget(
            UUID userId,
            HttpSession session,
            UUID widgetId,
            String name,
            String slug,
            JsonNode configuration,
            Integer expectedVersion) {
        Tenant tenant = resolveManagementTenant(userId, session);
        String normalizedName = normalizeName(name);
        String normalizedSlug = normalizeSlug(slug);
        validateConfiguration(configuration);

        Widget widget = findScopedWidget(tenant, widgetId);
        checkVersion(widget, expectedVersion);

        if (widgetRepository.existsByTenant_IdAndSlugAndIdNot(
                tenant.getId(), normalizedSlug, widgetId)) {
            throw new WidgetConflictException("A widget with this slug already exists in the organization");
        }

        widget.update(normalizedName, normalizedSlug, configuration);
        try {
            return widgetRepository.saveAndFlush(widget);
        } catch (DataIntegrityViolationException exception) {
            if (isSlugConstraintViolation(exception)) {
                throw new WidgetConflictException(
                        "A widget with this slug already exists in the organization", exception);
            }
            throw exception;
        }
    }

    @Transactional
    public Widget changeWidgetStatus(
            UUID userId,
            HttpSession session,
            UUID widgetId,
            WidgetStatus status,
            Integer expectedVersion) {
        if (status == null) {
            throw new IllegalArgumentException("status must not be null");
        }

        Tenant tenant = resolveManagementTenant(userId, session);
        Widget widget = findScopedWidget(tenant, widgetId);
        checkVersion(widget, expectedVersion);
        widget.setStatus(status);
        return widgetRepository.saveAndFlush(widget);
    }

    private Tenant resolveManagementTenant(UUID userId, HttpSession session) {
        if (userId == null) {
            throw new AccessDeniedException("Authenticated user is required");
        }
        Tenant tenant = tenantContextService.getActiveTenant(userId, session)
                .orElseThrow(ActiveTenantRequiredException::new);
        TenantMembership membership = tenantMembershipRepository
                .findByTenant_IdAndUser_Id(tenant.getId(), userId)
                .orElseThrow(() -> new AccessDeniedException("User is not a member of the active organization"));

        if (membership.getRole() != MembershipRole.OWNER && membership.getRole() != MembershipRole.ADMIN) {
            throw new AccessDeniedException("Owner or admin membership is required to manage widgets");
        }
        return tenant;
    }

    private Widget findScopedWidget(Tenant tenant, UUID widgetId) {
        if (widgetId == null) {
            throw new IllegalArgumentException("widgetId must not be null");
        }
        return widgetRepository.findByTenant_IdAndId(tenant.getId(), widgetId)
                .orElseThrow(() -> new WidgetNotFoundException("Widget not found"));
    }

    private String normalizeName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Widget name must not be blank");
        }
        String normalized = name.strip();
        if (normalized.length() > 200) {
            throw new IllegalArgumentException("Widget name must not exceed 200 characters");
        }
        return normalized;
    }

    private String normalizeSlug(String slug) {
        if (slug == null || slug.isBlank()) {
            throw new IllegalArgumentException("Widget slug must not be blank");
        }
        String normalized = slug.strip().toLowerCase(Locale.ROOT);
        if (normalized.length() > 100 || !normalized.matches("[a-z0-9]+(?:-[a-z0-9]+)*")) {
            throw new IllegalArgumentException("Widget slug must be 1-100 lowercase letters, digits, or hyphens");
        }
        return normalized;
    }

    private void validateConfiguration(JsonNode configuration) {
        if (configuration == null || !configuration.isObject()) {
            throw new IllegalArgumentException("Widget configuration must be a JSON object");
        }
    }

    private void checkVersion(Widget widget, Integer expectedVersion) {
        if (expectedVersion == null || expectedVersion != widget.getVersion()) {
            throw new ObjectOptimisticLockingFailureException(Widget.class, widget.getId());
        }
    }

    private boolean isSlugConstraintViolation(DataIntegrityViolationException exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation) {
                return "23505".equals(violation.getSQLException().getSQLState())
                        && WIDGET_SLUG_CONSTRAINT.equals(violation.getConstraintName());
            }
            cause = cause.getCause();
        }
        return false;
    }
}
