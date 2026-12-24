package com.flyrank.platform.ai.settings;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TenantAiSettingsRepository extends JpaRepository<TenantAiSettings, UUID> {
}
