# Ledgerly Finance Platform

Një skelet SaaS multi-tenant për agregim financiar, raportim tatimor dhe përpunim faturash. Repository është modular monolith: çdo modul Maven ka kufirin e vet dhe aplikacioni i monton si një deployable Spring Boot.

## Stack dhe module

- Java 21, Spring Boot 3.5, Maven; module `identity`, `banking`, `documents`, `reporting`, `audit` dhe `core`.
- Angular 22 standalone me TypeScript strict.
- PostgreSQL 16, migrime Flyway, tenant isolation me `FORCE ROW LEVEL SECURITY`.
- `outbox_events` transactional dhe worker i programuar, gati për zëvendësim me broker.

## Nisja lokale

Kërkohen Docker me Compose. Nga root-i:

```sh
cp .env.example .env
# Ndrysho password-et në .env para nisjes.
docker compose up --build
```

- UI: <http://localhost:4200>
- API health: <http://localhost:8080/health>
- PostgreSQL: `localhost:5432`, databaza `finance`

`docker compose` lexon kredencialet nga `.env`, i cili përjashtohet nga Git. `.env.example` përmban vetëm vlera orientuese; vendos password-e lokale të forta në `.env`. Flyway konfiguron rolin e aplikacionit nga `FINANCE_APP_PASSWORD`, edhe kur PostgreSQL përdor një volum ekzistues.

Profili `local` krijon demo user-in dhe tenant-in pas migrimeve. Hyr me:

- Email: `demo@ledgerly.local`
- Password: vlera `DEMO_PASSWORD` që vendose në `.env`
- Tenant ID: `11111111-1111-4111-8111-111111111111`

Këto vlera janë vetëm për Compose lokal; profili production nuk krijon llogari demo. Nëse përdor një volum ekzistues, ndërrimi i `DEMO_PASSWORD` në `.env` nuk ndryshon automatikisht hash-in e përdoruesit të krijuar më parë.

### Krijo tenant-in dhe llogarinë e parë

Migrimet krijojnë rolet, skemën dhe politikat, por nuk krijojnë llogari me fjalëkalim të paracaktuar. Në një terminal të dytë:

```sh
docker compose exec postgres psql -U finance_owner -d finance
```

Ekzekuto në `psql` (zëvendëso email-in dhe fjalëkalimin):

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

Përdor `tenant_id` e kthyer, email-in dhe fjalëkalimin në ekranin e hyrjes. Përdoruesit globalë ruhen një herë; membership-i dhe roli janë tenant-scoped. Për përdoruesit shtesë krijo rreshtin `users` me `crypt(..., gen_salt('bf', 12))` dhe një rresht `tenant_memberships` me njërin nga rolet `ADMIN`, `ANALYST` ose `AUDITOR`.

### Zhvillim pa Docker

Kërkohen JDK 21, Maven dhe Node.js 22.22.3+ ose 24.15+:

```sh
cd backend
mvn -pl application -am verify
cd ../frontend
npm ci
npm start
```

`npm start` proxy-on `/api` te `localhost:8080`. PostgreSQL duhet të jetë ngritur veçmas dhe të ketë rolin aplikativ `finance_app` si dhe rolin e migrimeve të konfiguruar me variablat `SPRING_DATASOURCE_*` dhe `SPRING_FLYWAY_*`.

## Rrjedhat kryesore

### Autentikimi, RBAC dhe RLS

API përdor HTTP Basic për demonstrimin lokal. Çdo kërkesë `/api/**` dërgon `X-Tenant-Id`; filtri identifikon përdoruesin e autentikuar dhe verifikon membership-in e tij në atë tenant para se të vendosë autoritetin RBAC. Fjalëkalimet ruhen si BCrypt (`pgcrypto` `crypt`).

Çdo transaksion i aplikacionit kalon në `TenantJdbc`: aktivizon rolin jo-superuser `finance_app`, pastaj vendos `app.tenant_id` dhe `app.user_id` transaction-locally. Politikat `FORCE ROW LEVEL SECURITY` filtrojnë dhe kufizojnë shkrimet. Tabela `users` është identitet global i përbashkët; membership-et dhe të gjitha tabelat e tjera të biznesit mbajnë `tenant_id`. Përdoruesi i migrimeve nuk duhet të ripërdoret për query të zakonshme të aplikacionit.

Në prodhim zëvendëso HTTP Basic me OIDC/OAuth2, përdor TLS, secret manager dhe kredenciale të ndara për migrime. Mos ekspozo portet lokale të Compose në internet.

### Importet bankare

`POST /api/banking/imports` validon kërkesën, normalizon kodet ISO-4217 dhe ruan event-in në outbox brenda transaksionit. Worker-i e lexon sipas tenant-it dhe inserton transaksionet me `UNIQUE (tenant_id, idempotency_key)`; dërgimi është at-least-once, ndërsa shkrimi i transaksionit është idempotent.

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

Ky endpoint është mock Open Banking; nuk bën konvertim FX. Valutat ruhen sipas kodit ISO të transaksionit dhe raportohen veçmas.

### Dokumentet

`POST /api/documents` pranon multipart `file` në format PDF ose JSON (deri në 25 MB). PDF-të kalojnë te provider-i deterministik mock dhe dalin `NEEDS_REVIEW`, për ta bërë rradhën e kontrollit të përdorshme lokalisht. JSON-i pranon vetëm fushat strikte të faturës (`vendor`, `invoiceNumber`, `issueDate`, `totalAmount`, `taxAmount`, `currency`); të dhënat e vlefshme me confidence të mock-ut kalojnë si `ACCEPTED`.

Candidate kalon gjithmonë në `InvoiceValidator` para se të ruhet si `extracted_data`; kandidatët e pavlefshëm marrin `REJECTED`. Rezultati i ekzekutimit ruan provider/model, kohën, koston e vlerësuar, confidence dhe validimin. Shtresa e provider-it nuk ka qasje për shkrim në tabelat e tjera financiare. Për përdorim real, zëvendëso provider-in mock me implementim të menaxhuar, ruajtje të enkriptuar të dokumenteve dhe politika retention sipas juridiksionit.

### Raportimi dhe auditimi

- `GET /api/reports/tax?from=YYYY-MM-DD&to=YYYY-MM-DD`: përmbledh lëvizjet bankare dhe TVSH-në e dokumenteve të pranuara, të grupuara sipas valutës.
- `GET /api/reports/tax.csv?...`: eksport CSV; endpoint-i JSON më sipër mbulon eksportin JSON.
- `POST /api/reports/tax?...`: ruan snapshot të raportit.
- `GET /api/audit`: deri në 500 ndryshimet më të fundit për tenant-in.

Audit trigger-at regjistrojnë aktorin, kohën, veprimin, entitetin dhe gjendjen para/pas. Përmbajtja binare e dokumentit nuk kopjohet në audit log. Roli i aplikacionit nuk ka leje `TRUNCATE`; trigger-i refuzon `UPDATE`/`DELETE` të audit log-ut.

Përmbledhja është agregim operacional; nuk zbaton rregulla tatimore specifike për Zvicrën, Gjermaninë ose Mbretërinë e Bashkuar dhe nuk është deklaratë tatimore ligjore.

## API dhe autorizimi

Të gjitha endpoint-et përveç `/health` kërkojnë autentikim dhe membership në tenant:

| Endpoint | ADMIN | ANALYST | AUDITOR |
|---|:---:|:---:|:---:|
| `POST /api/banking/imports` | ✓ | ✓ | |
| `GET /api/banking/transactions` | ✓ | ✓ | ✓ |
| `POST /api/documents` | ✓ | ✓ | |
| `GET /api/documents` | ✓ | ✓ | ✓ |
| `GET /api/reports/tax`, `.csv` | ✓ | ✓ | ✓ |
| `POST /api/reports/tax` | ✓ | ✓ | |
| `GET /api/audit` | ✓ | ✓ | ✓ |

## Testimi

`MultiTenantImportIntegrationTest` përdor PostgreSQL 16 Testcontainers. Provohet që importi është asinkron, dublikatat me të njëjtin idempotency key rezultojnë në një transaksion, RLS fsheh të dhënat e tenant-it tjetër dhe anëtarësimi pengon përdorimin e tenant-it të huaj. Testi shënohet disabled kur Docker nuk është i disponueshëm.

```sh
cd backend
mvn -pl application -am verify
```
