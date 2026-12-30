CREATE TABLE audit_log (
    tenant_id uuid NOT NULL REFERENCES tenants (tenant_id),
    audit_id uuid NOT NULL DEFAULT gen_random_uuid(),
    actor_user_id uuid REFERENCES users (user_id),
    occurred_at timestamptz NOT NULL DEFAULT now(),
    action text NOT NULL,
    entity_type text NOT NULL,
    entity_id uuid NOT NULL,
    before_state jsonb,
    after_state jsonb,
    PRIMARY KEY (tenant_id, audit_id)
);

CREATE INDEX audit_log_tenant_occurred_at_idx
    ON audit_log (tenant_id, occurred_at DESC);

CREATE FUNCTION current_tenant_id() RETURNS uuid
LANGUAGE sql STABLE
AS $$
    SELECT nullif(current_setting('app.tenant_id', true), '')::uuid
$$;

CREATE FUNCTION audit_business_change() RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
    row_data jsonb;
    before_data jsonb;
    after_data jsonb;
    tenant_value uuid;
    entity_value uuid;
BEGIN
    row_data := CASE WHEN TG_OP = 'DELETE' THEN to_jsonb(OLD) ELSE to_jsonb(NEW) END;
    IF TG_TABLE_NAME = 'documents' THEN
        before_data := CASE WHEN TG_OP IN ('UPDATE', 'DELETE') THEN to_jsonb(OLD) - 'content' END;
        after_data := CASE WHEN TG_OP IN ('INSERT', 'UPDATE') THEN to_jsonb(NEW) - 'content' END;
    ELSE
        before_data := CASE WHEN TG_OP IN ('UPDATE', 'DELETE') THEN to_jsonb(OLD) END;
        after_data := CASE WHEN TG_OP IN ('INSERT', 'UPDATE') THEN to_jsonb(NEW) END;
    END IF;
    tenant_value := (row_data ->> 'tenant_id')::uuid;
    entity_value := COALESCE(
        (row_data ->> 'transaction_id')::uuid,
        (row_data ->> 'document_id')::uuid,
        (row_data ->> 'tax_report_id')::uuid,
        (row_data ->> 'bank_connection_id')::uuid,
        (row_data ->> 'extraction_run_id')::uuid,
        (row_data ->> 'user_id')::uuid,
        (row_data ->> 'tenant_id')::uuid
    );

    INSERT INTO audit_log (
        tenant_id, actor_user_id, action, entity_type, entity_id, before_state, after_state
    ) VALUES (
        tenant_value,
        nullif(current_setting('app.user_id', true), '')::uuid,
        TG_OP,
        TG_TABLE_NAME,
        entity_value,
        before_data,
        after_data
    );

    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END;
$$;

DO $$
DECLARE
    table_name text;
BEGIN
    FOREACH table_name IN ARRAY ARRAY[
        'tenants',
        'tenant_memberships',
        'bank_connections',
        'bank_transactions',
        'documents',
        'document_extraction_runs',
        'tax_reports',
        'outbox_events',
        'audit_log'
    ]
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', table_name);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', table_name);
        EXECUTE format(
            'CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant_id()) WITH CHECK (tenant_id = current_tenant_id())',
            table_name
        );
    END LOOP;
END;
$$;

CREATE FUNCTION prevent_audit_log_mutation() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only';
END;
$$;

CREATE TRIGGER audit_log_no_update_or_delete
BEFORE UPDATE OR DELETE ON audit_log
FOR EACH ROW EXECUTE FUNCTION prevent_audit_log_mutation();

DO $$
DECLARE
    table_name text;
BEGIN
    FOREACH table_name IN ARRAY ARRAY[
        'tenants',
        'tenant_memberships',
        'bank_connections',
        'bank_transactions',
        'documents',
        'document_extraction_runs',
        'tax_reports'
    ]
    LOOP
        EXECUTE format(
            'CREATE TRIGGER audit_%I_change AFTER INSERT OR UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION audit_business_change()',
            table_name, table_name
        );
    END LOOP;
END;
$$;

GRANT EXECUTE ON FUNCTION current_tenant_id() TO finance_app;
GRANT EXECUTE ON FUNCTION audit_business_change() TO finance_app;
GRANT EXECUTE ON FUNCTION prevent_audit_log_mutation() TO finance_app;
