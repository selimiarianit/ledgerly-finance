# ADR 0002: PostgreSQL tenant isolation

- Status: Accepted
- Decision: Store `tenant_id` on each tenant-scoped business row and enforce isolation with forced PostgreSQL RLS policies using transaction-local `app.tenant_id`. Application connections use a non-superuser, non-`BYPASSRLS` role; the migration owner is not used for application queries.
- Trade-off: RLS protects against omitted application predicates but requires tenant context to be set on every transaction. Tenant provisioning uses a separately controlled privileged path.
