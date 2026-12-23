package com.flyrank.platform.widget;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WidgetRepository extends JpaRepository<Widget, UUID> {

    List<Widget> findAllByTenant_IdOrderByCreatedAtDesc(UUID tenantId);

    Optional<Widget> findByTenant_IdAndId(UUID tenantId, UUID widgetId);

    Optional<Widget> findByPublicIdAndStatus(UUID publicId, WidgetStatus status);

    @Query(value = """
            SELECT * FROM widgets
            WHERE tenant_id = :tenantId AND id = :widgetId AND status = 'active'
            FOR UPDATE
            """, nativeQuery = true)
    Optional<Widget> lockActiveByTenantAndId(
            @Param("tenantId") UUID tenantId,
            @Param("widgetId") UUID widgetId);

    boolean existsByTenant_IdAndSlug(UUID tenantId, String slug);

    boolean existsByTenant_IdAndSlugAndIdNot(UUID tenantId, String slug, UUID widgetId);
}
