CREATE EXTENSION IF NOT EXISTS pgcrypto;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'finance_app') THEN
        CREATE ROLE finance_app NOLOGIN NOSUPERUSER NOBYPASSRLS;
    END IF;
END;
$$;

CREATE TABLE tenants (
    tenant_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name text NOT NULL,
    country_code char(2) NOT NULL CHECK (country_code IN ('CH', 'DE', 'GB')),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE users (
    user_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    email text NOT NULL UNIQUE,
    display_name text NOT NULL,
    password_hash text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE tenant_memberships (
    tenant_id uuid NOT NULL REFERENCES tenants (tenant_id),
    user_id uuid NOT NULL REFERENCES users (user_id),
    role text NOT NULL CHECK (role IN ('ADMIN', 'ANALYST', 'AUDITOR')),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, user_id)
);

CREATE TABLE bank_connections (
    tenant_id uuid NOT NULL REFERENCES tenants (tenant_id),
    bank_connection_id uuid NOT NULL DEFAULT gen_random_uuid(),
    provider text NOT NULL,
    external_account_id text NOT NULL,
    currency char(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, bank_connection_id),
    UNIQUE (tenant_id, provider, external_account_id)
);

CREATE TABLE bank_transactions (
    tenant_id uuid NOT NULL REFERENCES tenants (tenant_id),
    transaction_id uuid NOT NULL DEFAULT gen_random_uuid(),
    bank_connection_id uuid NOT NULL,
    idempotency_key text NOT NULL CHECK (length(idempotency_key) BETWEEN 1 AND 200),
    booked_at date NOT NULL,
    amount numeric(19, 4) NOT NULL,
    currency char(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    description text NOT NULL CHECK (length(description) BETWEEN 1 AND 500),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, transaction_id),
    UNIQUE (tenant_id, idempotency_key),
    FOREIGN KEY (tenant_id, bank_connection_id)
        REFERENCES bank_connections (tenant_id, bank_connection_id)
);

CREATE TABLE documents (
    tenant_id uuid NOT NULL REFERENCES tenants (tenant_id),
    document_id uuid NOT NULL DEFAULT gen_random_uuid(),
    original_filename text NOT NULL CHECK (length(original_filename) BETWEEN 1 AND 255),
    media_type text NOT NULL CHECK (media_type IN ('application/pdf', 'application/json')),
    status text NOT NULL CHECK (status IN ('PROCESSING', 'NEEDS_REVIEW', 'ACCEPTED', 'REJECTED')),
    content bytea NOT NULL,
    extracted_data jsonb,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, document_id)
);

CREATE TABLE document_extraction_runs (
    tenant_id uuid NOT NULL,
    extraction_run_id uuid NOT NULL DEFAULT gen_random_uuid(),
    document_id uuid NOT NULL,
    provider text NOT NULL,
    model text NOT NULL,
    response_time_ms bigint NOT NULL CHECK (response_time_ms >= 0),
    estimated_cost numeric(12, 6) NOT NULL CHECK (estimated_cost >= 0),
    validation_result jsonb NOT NULL,
    confidence numeric(4, 3) NOT NULL CHECK (confidence BETWEEN 0 AND 1),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, extraction_run_id),
    FOREIGN KEY (tenant_id, document_id)
        REFERENCES documents (tenant_id, document_id)
);

CREATE TABLE tax_reports (
    tenant_id uuid NOT NULL REFERENCES tenants (tenant_id),
    tax_report_id uuid NOT NULL DEFAULT gen_random_uuid(),
    period_start date NOT NULL,
    period_end date NOT NULL,
    currency text NOT NULL CHECK (currency = 'MIX' OR currency ~ '^[A-Z]{3}$'),
    totals jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, tax_report_id),
    CHECK (period_end >= period_start)
);

CREATE TABLE outbox_events (
    tenant_id uuid NOT NULL REFERENCES tenants (tenant_id),
    event_id uuid NOT NULL DEFAULT gen_random_uuid(),
    actor_user_id uuid REFERENCES users (user_id),
    aggregate_type text NOT NULL,
    aggregate_id uuid NOT NULL,
    event_type text NOT NULL,
    payload jsonb NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz,
    PRIMARY KEY (tenant_id, event_id)
);

CREATE INDEX bank_transactions_tenant_booked_at_idx
    ON bank_transactions (tenant_id, booked_at);
CREATE INDEX documents_tenant_status_created_at_idx
    ON documents (tenant_id, status, created_at);
CREATE INDEX outbox_events_unpublished_idx
    ON outbox_events (occurred_at) WHERE published_at IS NULL;

GRANT USAGE ON SCHEMA public TO finance_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO finance_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO finance_app;
