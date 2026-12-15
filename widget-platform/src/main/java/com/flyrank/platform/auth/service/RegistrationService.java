package com.flyrank.platform.auth.service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.flyrank.platform.auth.dto.RegistrationRequest;
import com.flyrank.platform.tenant.service.ConflictException;
import com.flyrank.platform.tenant.service.TenantOnboardingService;
import com.flyrank.platform.user.PlatformUser;
import com.flyrank.platform.user.PlatformUserRepository;

@Service
public class RegistrationService {

    private static final String EMAIL_UNIQUE_INDEX = "users_email_lower_uq";
    private static final int BCRYPT_MAX_PASSWORD_BYTES = 72;

    private final PlatformUserRepository platformUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final TenantOnboardingService tenantOnboardingService;

    public RegistrationService(
            PlatformUserRepository platformUserRepository,
            PasswordEncoder passwordEncoder,
            TenantOnboardingService tenantOnboardingService) {
        this.platformUserRepository = platformUserRepository;
        this.passwordEncoder = passwordEncoder;
        this.tenantOnboardingService = tenantOnboardingService;
    }

    @Transactional
    public void register(RegistrationRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Registration details are required");
        }

        String email = normalizeEmail(request.getEmail());
        String password = request.getPassword();
        if (password == null || password.isBlank()) {
            throw new IllegalArgumentException("Password must not be blank");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_PASSWORD_BYTES) {
            throw new IllegalArgumentException("Password must not exceed 72 UTF-8 bytes");
        }

        if (platformUserRepository.findByEmailIgnoreCase(email).isPresent()) {
            throw new ConflictException("An account with this email already exists");
        }

        PlatformUser user = new PlatformUser(
                email,
                passwordEncoder.encode(password),
                request.getDisplayName().strip());
        try {
            user = platformUserRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            if (isEmailUniqueViolation(exception)) {
                throw new ConflictException("An account with this email already exists", exception);
            }
            throw exception;
        }

        tenantOnboardingService.createOrganization(
                user, request.getOrganizationName(), request.getOrganizationSlug());
    }

    private String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Email must not be blank");
        }
        return email.strip().toLowerCase(Locale.ROOT);
    }

    private boolean isEmailUniqueViolation(DataIntegrityViolationException exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation) {
                return "23505".equals(violation.getSQLException().getSQLState())
                        && EMAIL_UNIQUE_INDEX.equals(violation.getConstraintName());
            }
            cause = cause.getCause();
        }
        return false;
    }
}
