ALTER TABLE ai_usage
    ADD COLUMN reserved_cost_usd NUMERIC(12, 9) NOT NULL DEFAULT 0,
    ADD COLUMN confirmed_cost_usd NUMERIC(12, 9) NOT NULL DEFAULT 0,
    ADD COLUMN unknown_cost_usd NUMERIC(12, 9) NOT NULL DEFAULT 0;

UPDATE ai_usage
SET
    reserved_cost_usd = CASE
        WHEN status = 'PROCESSING' THEN estimated_cost_usd
        ELSE 0
    END,
    confirmed_cost_usd = CASE
        WHEN status = 'SUCCEEDED' THEN estimated_cost_usd
        ELSE 0
    END,
    unknown_cost_usd = CASE
        WHEN status = 'FAILED' THEN estimated_cost_usd
        ELSE 0
    END;

ALTER TABLE ai_usage DROP CONSTRAINT ai_usage_status_valid;
ALTER TABLE ai_usage ADD CONSTRAINT ai_usage_status_valid
    CHECK (status IN ('PROCESSING', 'SUCCEEDED', 'FAILED', 'UNRECONCILED'));

ALTER TABLE ai_usage
    ADD CONSTRAINT ai_usage_reserved_cost_nonnegative CHECK (reserved_cost_usd >= 0),
    ADD CONSTRAINT ai_usage_confirmed_cost_nonnegative CHECK (confirmed_cost_usd >= 0),
    ADD CONSTRAINT ai_usage_unknown_cost_nonnegative CHECK (unknown_cost_usd >= 0);
