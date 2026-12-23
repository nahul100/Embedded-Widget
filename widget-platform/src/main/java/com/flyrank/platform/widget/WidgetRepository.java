package com.flyrank.platform.widget;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;

import jakarta.persistence.LockModeType;

public interface WidgetRepository extends JpaRepository<Widget, UUID> {

    List<Widget> findAllByTenant_IdOrderByCreatedAtDesc(UUID tenantId);

    Optional<Widget> findByTenant_IdAndId(UUID tenantId, UUID widgetId);

    Optional<Widget> findByPublicIdAndStatus(UUID publicId, WidgetStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Widget> findByTenant_IdAndIdAndStatus(UUID tenantId, UUID widgetId, WidgetStatus status);

    boolean existsByTenant_IdAndSlug(UUID tenantId, String slug);

    boolean existsByTenant_IdAndSlugAndIdNot(UUID tenantId, String slug, UUID widgetId);
}
