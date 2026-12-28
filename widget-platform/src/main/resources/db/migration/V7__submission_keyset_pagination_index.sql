CREATE INDEX submissions_tenant_submitted_id_idx
    ON submissions (tenant_id, submitted_at DESC, id DESC);
