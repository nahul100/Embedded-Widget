CREATE TABLE tenant_ai_settings (
    tenant_id UUID PRIMARY KEY,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    monthly_budget_usd NUMERIC(12, 6) NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT tenant_ai_settings_tenant_fk
        FOREIGN KEY (tenant_id) REFERENCES tenants (id) ON DELETE CASCADE,
    CONSTRAINT tenant_ai_settings_budget_nonnegative CHECK (monthly_budget_usd >= 0)
);

CREATE TABLE lead_analysis (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL,
    submission_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    analysis_result JSONB,
    attempts INTEGER NOT NULL DEFAULT 0,
    available_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processing_started_at TIMESTAMPTZ,
    last_error VARCHAR(120),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT lead_analysis_tenant_submission_fk
        FOREIGN KEY (tenant_id, submission_id)
        REFERENCES submissions (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT lead_analysis_tenant_id_id_uq UNIQUE (tenant_id, id),
    CONSTRAINT lead_analysis_submission_uq UNIQUE (tenant_id, submission_id),
    CONSTRAINT lead_analysis_status_valid
        CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'FAILED', 'SKIPPED')),
    CONSTRAINT lead_analysis_attempts_nonnegative CHECK (attempts >= 0),
    CONSTRAINT lead_analysis_result_object
        CHECK (analysis_result IS NULL OR jsonb_typeof(analysis_result) = 'object')
);

CREATE INDEX lead_analysis_delivery_idx
    ON lead_analysis (status, available_at, created_at);
CREATE INDEX lead_analysis_tenant_status_idx
    ON lead_analysis (tenant_id, status, created_at DESC);

CREATE TABLE ai_usage (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL,
    submission_id UUID NOT NULL,
    provider VARCHAR(40) NOT NULL,
    model VARCHAR(120) NOT NULL,
    input_tokens INTEGER NOT NULL DEFAULT 0,
    output_tokens INTEGER NOT NULL DEFAULT 0,
    estimated_cost_usd NUMERIC(12, 9) NOT NULL DEFAULT 0,
    status VARCHAR(20) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ai_usage_tenant_submission_fk
        FOREIGN KEY (tenant_id, submission_id)
        REFERENCES submissions (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT ai_usage_tokens_nonnegative CHECK (input_tokens >= 0 AND output_tokens >= 0),
    CONSTRAINT ai_usage_cost_nonnegative CHECK (estimated_cost_usd >= 0),
    CONSTRAINT ai_usage_status_valid CHECK (status IN ('PROCESSING', 'SUCCEEDED', 'FAILED'))
);

CREATE INDEX ai_usage_tenant_created_idx ON ai_usage (tenant_id, created_at DESC);
CREATE INDEX ai_usage_budget_idx ON ai_usage (tenant_id, status, created_at);
