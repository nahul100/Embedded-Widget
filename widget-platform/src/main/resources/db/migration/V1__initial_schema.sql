CREATE TABLE tenants (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name VARCHAR(200) NOT NULL,
    slug VARCHAR(100) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT tenants_name_not_blank CHECK (btrim(name) <> ''),
    CONSTRAINT tenants_slug_not_blank CHECK (btrim(slug) <> '')
);

CREATE TABLE users (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email VARCHAR(320) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT users_email_not_blank CHECK (btrim(email) <> ''),
    CONSTRAINT users_password_hash_not_blank CHECK (btrim(password_hash) <> ''),
    CONSTRAINT users_display_name_not_blank CHECK (btrim(display_name) <> '')
);

CREATE UNIQUE INDEX users_email_lower_uq ON users (lower(email));

CREATE TABLE tenant_memberships (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL,
    user_id UUID NOT NULL,
    role VARCHAR(30) NOT NULL DEFAULT 'member',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT tenant_memberships_tenant_fk
        FOREIGN KEY (tenant_id) REFERENCES tenants (id) ON DELETE CASCADE,
    CONSTRAINT tenant_memberships_user_fk
        FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT tenant_memberships_tenant_user_uq UNIQUE (tenant_id, user_id),
    CONSTRAINT tenant_memberships_tenant_id_id_uq UNIQUE (tenant_id, id),
    CONSTRAINT tenant_memberships_role_valid
        CHECK (role IN ('owner', 'admin', 'member'))
);

CREATE INDEX tenant_memberships_user_idx ON tenant_memberships (user_id);

CREATE TABLE widgets (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    public_id UUID NOT NULL DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL,
    name VARCHAR(200) NOT NULL,
    slug VARCHAR(100) NOT NULL,
    configuration JSONB NOT NULL DEFAULT '{}'::JSONB,
    status VARCHAR(20) NOT NULL DEFAULT 'active',
    version INTEGER NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT widgets_tenant_fk
        FOREIGN KEY (tenant_id) REFERENCES tenants (id) ON DELETE CASCADE,
    CONSTRAINT widgets_public_id_uq UNIQUE (public_id),
    CONSTRAINT widgets_tenant_slug_uq UNIQUE (tenant_id, slug),
    CONSTRAINT widgets_tenant_id_id_uq UNIQUE (tenant_id, id),
    CONSTRAINT widgets_name_not_blank CHECK (btrim(name) <> ''),
    CONSTRAINT widgets_slug_not_blank CHECK (btrim(slug) <> ''),
    CONSTRAINT widgets_configuration_object
        CHECK (jsonb_typeof(configuration) = 'object'),
    CONSTRAINT widgets_status_valid CHECK (status IN ('active', 'inactive')),
    CONSTRAINT widgets_version_positive CHECK (version > 0)
);

CREATE TABLE submissions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL,
    widget_id UUID NOT NULL,
    idempotency_key VARCHAR(255),
    payload JSONB NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'received',
    submitted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT submissions_tenant_widget_fk
        FOREIGN KEY (tenant_id, widget_id)
        REFERENCES widgets (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT submissions_tenant_id_id_uq UNIQUE (tenant_id, id),
    CONSTRAINT submissions_tenant_widget_idempotency_uq
        UNIQUE (tenant_id, widget_id, idempotency_key),
    CONSTRAINT submissions_idempotency_key_not_blank
        CHECK (idempotency_key IS NULL OR idempotency_key ~ '[^[:space:]]'),
    CONSTRAINT submissions_payload_object
        CHECK (jsonb_typeof(payload) = 'object'),
    CONSTRAINT submissions_status_valid
        CHECK (status IN ('received', 'processing', 'processed', 'failed'))
);

CREATE INDEX submissions_tenant_widget_created_idx
    ON submissions (tenant_id, widget_id, created_at DESC);
CREATE INDEX submissions_tenant_status_created_idx
    ON submissions (tenant_id, status, created_at DESC);

CREATE TABLE notification_outbox (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL,
    submission_id UUID,
    event_type VARCHAR(100) NOT NULL,
    payload JSONB NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'pending',
    attempts INTEGER NOT NULL DEFAULT 0,
    available_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    sent_at TIMESTAMPTZ,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT notification_outbox_tenant_fk
        FOREIGN KEY (tenant_id) REFERENCES tenants (id) ON DELETE CASCADE,
    CONSTRAINT notification_outbox_tenant_submission_fk
        FOREIGN KEY (tenant_id, submission_id)
        REFERENCES submissions (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT notification_outbox_event_type_not_blank
        CHECK (btrim(event_type) <> ''),
    CONSTRAINT notification_outbox_payload_object
        CHECK (jsonb_typeof(payload) = 'object'),
    CONSTRAINT notification_outbox_status_valid
        CHECK (status IN ('pending', 'processing', 'sent', 'failed')),
    CONSTRAINT notification_outbox_attempts_nonnegative CHECK (attempts >= 0)
);

CREATE INDEX notification_outbox_delivery_idx
    ON notification_outbox (status, available_at, created_at);
CREATE INDEX notification_outbox_tenant_submission_idx
    ON notification_outbox (tenant_id, submission_id);
