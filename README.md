# Ledgerly Finance Platform

A multi-tenant SaaS starter for financial aggregation, tax reporting, and invoice processing. The repository is a modular monolith: each Maven module has a clear boundary, and the application assembles them into a single Spring Boot deployable.

## Stack and modules

- Java 21, Spring Boot 3.5, and Maven; modules: `identity`, `banking`, `documents`, `reporting`, `audit`, and `core`.
- Angular 22 standalone components with strict TypeScript.
- PostgreSQL 16, Flyway migrations, and tenant isolation with `FORCE ROW LEVEL SECURITY`.
- Transactional `outbox_events` and a scheduled worker, ready to be replaced by a message broker.

## Run locally

Docker with Compose is required. From the repository root:

```sh
cp .env.example .env
# Replace the passwords in .env before starting.
docker compose up --build
```

- UI: <http://localhost:4200>
- API health: <http://localhost:8080/health>
- PostgreSQL: `localhost:5432`, database `finance`

Docker Compose reads credentials from `.env`, which is excluded from Git. `.env.example` contains example values only; set strong local passwords in `.env`. Flyway configures the application role using `FINANCE_APP_PASSWORD`, including when PostgreSQL uses an existing volume.

The `local` profile creates a demo user and tenant after migrations. Sign in with:

- Email: `demo@ledgerly.local`
- Password: the `DEMO_PASSWORD` value you set in `.env`
- Tenant ID: `11111111-1111-4111-8111-111111111111`

These credentials are for local Compose use only; the production profile does not create a demo account. If you use an existing volume, changing `DEMO_PASSWORD` in `.env` does not automatically update the password hash of a user that was already created.

### Create the first tenant and account

Migrations create roles, schema, and policies, but do not create an account with a default password. In a second terminal:

```sh
docker compose exec postgres psql -U finance_owner -d finance
```

Run this in `psql` (replace the email and password):

```sql
WITH new_tenant AS (
  INSERT INTO tenants (name, country_code)
  VALUES ('Demo Company', 'CH')
  RETURNING tenant_id
),
new_user AS (
  INSERT INTO users (email, display_name, password_hash)
  VALUES ('admin@example.test', 'Demo Admin', crypt('replace-this-password', gen_salt('bf', 12)))
  RETURNING user_id
)
INSERT INTO tenant_memberships (tenant_id, user_id, role)
SELECT new_tenant.tenant_id, new_user.user_id, 'ADMIN'
FROM new_tenant CROSS JOIN new_user
RETURNING tenant_id;
```

Use the returned `tenant_id`, email, and password on the sign-in page. Global users are stored once; membership and role are tenant-scoped. To add users, create a row in `users` using `crypt(..., gen_salt('bf', 12))` and a corresponding row in `tenant_memberships` with one of the `ADMIN`, `ANALYST`, or `AUDITOR` roles.

### Develop without Docker

JDK 21, Maven, and Node.js 22.22.3+ or 24.15+ are required:

```sh
cd backend
mvn -pl application -am verify
cd ../frontend
npm ci
npm start
```

`npm start` proxies `/api` to `localhost:8080`. PostgreSQL must be started separately and have the `finance_app` application role configured. Set the migration and datasource credentials through `SPRING_DATASOURCE_*` and `SPRING_FLYWAY_*` environment variables.

## Main workflows

### Authentication, RBAC, and RLS

The API uses HTTP Basic for the local demo. Each `/api/**` request sends `X-Tenant-Id`; a filter identifies the authenticated user and verifies their membership in that tenant before setting RBAC authorities. Passwords are stored as BCrypt hashes (`pgcrypto` `crypt`).

Every application transaction goes through `TenantJdbc`: it activates the non-superuser `finance_app` role, then sets `app.tenant_id` and `app.user_id` transaction-locally. `FORCE ROW LEVEL SECURITY` policies filter rows and constrain writes. The `users` table stores shared global identities; memberships and all other business tables carry `tenant_id`. The migration user must not be reused for routine application queries.

For production, replace HTTP Basic with OIDC/OAuth2, use TLS and a secret manager, and use separate migration credentials. Do not expose local Compose ports to the internet.

### Banking imports

`POST /api/banking/imports` validates the request, normalizes ISO-4217 currency codes, and writes an event to the outbox within the transaction. A worker reads events by tenant and inserts transactions with `UNIQUE (tenant_id, idempotency_key)`. Delivery is at-least-once, while transaction writes are idempotent.

```json
{
  "accountId": "mock-account-1",
  "currency": "EUR",
  "transactions": [{
    "idempotencyKey": "statement-line-42",
    "bookedAt": "2026-01-15",
    "amount": -24.5,
    "currency": "EUR",
    "description": "Office supplies"
  }]
}
```

This endpoint uses a mock Open Banking provider and does not perform FX conversion. Currencies are stored using each transaction's ISO code and reported separately.

### Documents

`POST /api/documents` accepts a multipart `file` in PDF or JSON format (up to 25 MB). PDFs are sent to a deterministic mock provider and marked `NEEDS_REVIEW` so the review queue can be exercised locally. JSON accepts only the strict invoice fields (`vendor`, `invoiceNumber`, `issueDate`, `totalAmount`, `taxAmount`, `currency`); valid data with the mock provider's confidence is marked `ACCEPTED`.

Every candidate passes through `InvoiceValidator` before it is stored as `extracted_data`; invalid candidates are marked `REJECTED`. The extraction record stores the provider/model, response time, estimated cost, confidence, and validation result. The provider layer cannot write directly to other financial tables. For real use, replace the mock provider with a managed implementation, encrypted document storage, and retention policies appropriate to the jurisdiction.

### Reporting and auditing

- `GET /api/reports/tax?from=YYYY-MM-DD&to=YYYY-MM-DD`: summarizes banking activity and tax from accepted invoices, grouped by currency.
- `GET /api/reports/tax.csv?...`: CSV export; the JSON endpoint above provides JSON output.
- `POST /api/reports/tax?...`: saves a report snapshot.
- `GET /api/audit`: returns up to the 500 most recent changes for the tenant.

Audit triggers record the actor, timestamp, action, entity, and before/after state. Binary document contents are not copied into the audit log. The application role has no `TRUNCATE` permission; triggers reject `UPDATE` and `DELETE` operations on the audit log.

The summary is an operational aggregation; it does not implement tax rules specific to Switzerland, Germany, or the United Kingdom and is not a legal tax filing.

## API and authorization

All endpoints except `/health` require authentication and tenant membership:

| Endpoint | ADMIN | ANALYST | AUDITOR |
|---|:---:|:---:|:---:|
| `POST /api/banking/imports` | ✓ | ✓ | |
| `GET /api/banking/transactions` | ✓ | ✓ | ✓ |
| `POST /api/documents` | ✓ | ✓ | |
| `GET /api/documents` | ✓ | ✓ | ✓ |
| `GET /api/reports/tax`, `.csv` | ✓ | ✓ | ✓ |
| `POST /api/reports/tax` | ✓ | ✓ | |
| `GET /api/audit` | ✓ | ✓ | ✓ |

## Testing

`MultiTenantImportIntegrationTest` uses PostgreSQL 16 Testcontainers. It verifies asynchronous import, deduplication by idempotency key, RLS isolation between tenants, and membership checks that prevent access to another tenant. The test is disabled when Docker is unavailable.

```sh
cd backend
mvn -pl application -am verify
```
