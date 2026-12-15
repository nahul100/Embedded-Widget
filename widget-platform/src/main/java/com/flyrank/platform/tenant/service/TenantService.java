package com.flyrank.platform.tenant.service;

import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.tenant.TenantRepository;

import jakarta.persistence.EntityNotFoundException;

@Service
public class TenantService {

    private static final String SLUG_CONSTRAINT_NAME = "tenants_slug_key";

    private final TenantRepository tenantRepository;

    public TenantService(TenantRepository tenantRepository) {
        this.tenantRepository = tenantRepository;
    }

    @Transactional
    public Tenant createTenant(String name, String slug) {
        String normalizedName = normalizeRequired(name, "name", 200);
        String normalizedSlug = normalizeRequired(slug, "slug", 100);

        if (tenantRepository.findBySlug(normalizedSlug).isPresent()) {
            throw new ConflictException("A tenant with this slug already exists");
        }

        try {
            return tenantRepository.saveAndFlush(new Tenant(normalizedName, normalizedSlug));
        } catch (DataIntegrityViolationException exception) {
            if (isSlugConstraintViolation(exception)) {
                throw new ConflictException("A tenant with this slug already exists", exception);
            }
            throw exception;
        }
    }

    @Transactional(readOnly = true)
    public Tenant getTenantById(UUID id) {
        return tenantRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Tenant not found: " + id));
    }

    @Transactional(readOnly = true)
    public Tenant getTenantBySlug(String slug) {
        String normalizedSlug = normalizeRequired(slug, "slug", 100);
        return tenantRepository.findBySlug(normalizedSlug)
                .orElseThrow(() -> new EntityNotFoundException("Tenant not found: " + normalizedSlug));
    }

    private String normalizeRequired(String value, String field, int maxLength) {
        if (value == null) {
            throw new IllegalArgumentException(field + " must not be null");
        }

        String normalizedValue = value.strip();
        if (normalizedValue.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        if (normalizedValue.length() > maxLength) {
            throw new IllegalArgumentException(field + " must not exceed " + maxLength + " characters");
        }

        return normalizedValue;
    }

    private boolean isSlugConstraintViolation(DataIntegrityViolationException exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation) {
                return "23505".equals(violation.getSQLException().getSQLState())
                        && SLUG_CONSTRAINT_NAME.equals(violation.getConstraintName());
            }
            cause = cause.getCause();
        }
        return false;
    }
}
