ALTER TABLE tenant_ai_settings
    ADD COLUMN privacy_disclosure_accepted BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN privacy_disclosure_version VARCHAR(20),
    ADD COLUMN privacy_disclosed_at TIMESTAMPTZ;

ALTER TABLE tenant_ai_settings
    ADD CONSTRAINT tenant_ai_privacy_disclosure_consistent CHECK (
        (privacy_disclosure_accepted = FALSE
            AND privacy_disclosure_version IS NULL
            AND privacy_disclosed_at IS NULL)
        OR
        (privacy_disclosure_accepted = TRUE
            AND privacy_disclosure_version IS NOT NULL
            AND privacy_disclosed_at IS NOT NULL)
    );
