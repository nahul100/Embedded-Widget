-- flyway:executeInTransaction=false
CREATE INDEX CONCURRENTLY widgets_tenant_created_idx
    ON widgets (tenant_id, created_at DESC);
