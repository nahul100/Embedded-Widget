ALTER TABLE ai_usage
    ADD COLUMN estimated_input_tokens INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN tokenizer VARCHAR(20),
    ADD COLUMN pricing_version VARCHAR(64),
    ADD COLUMN input_price_usd_per_million NUMERIC(12, 9),
    ADD COLUMN output_price_usd_per_million NUMERIC(12, 9);

UPDATE ai_usage
SET estimated_input_tokens = input_tokens,
    pricing_version = 'legacy-untracked';

ALTER TABLE ai_usage
    ADD CONSTRAINT ai_usage_estimated_tokens_nonnegative CHECK (estimated_input_tokens >= 0),
    ADD CONSTRAINT ai_usage_input_price_nonnegative
        CHECK (input_price_usd_per_million IS NULL OR input_price_usd_per_million >= 0),
    ADD CONSTRAINT ai_usage_output_price_nonnegative
        CHECK (output_price_usd_per_million IS NULL OR output_price_usd_per_million >= 0);
