CREATE INDEX submissions_tenant_widget_submitted_id_idx
    ON submissions (tenant_id, widget_id, submitted_at DESC, id DESC);

CREATE INDEX submissions_tenant_status_submitted_id_idx
    ON submissions (tenant_id, status, submitted_at DESC, id DESC);
