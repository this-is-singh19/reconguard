# ADR 0026: Tenant isolation: repository filter plus Postgres row-level security

- **Status:** Accepted (policies written; not run against Postgres in this environment)
- **Date:** 2026-11-30
- **Source:** task G1.7; supersedes the "RLS later" notes in ADR 0012 and 0019

## Context
Isolation was by code only: every query filtered on `tenant_id`. One forgotten filter leaks data across tenants.

## Decision
Add Postgres RLS (migration V17) as a second layer on the engine-owned tables `transactions`, `pending_legs`, `match_groups`, `inbox_messages` and `gateway_profiles`. Policy: `tenant_id = current_setting('app.tenant_id', true)` (with `WITH CHECK` for writes), `FORCE ROW LEVEL SECURITY` so the table owner is bound too.

Setting the tenant: `TenantRlsJpaDialect` (installed by `TenantRlsConfig`) runs `set_config('app.tenant_id', ?, true)` at the start of every JPA transaction. The value is transaction-local, so a pooled connection never carries a tenant to the next transaction. The tenant is `TenantContext` (Kafka consumers) or, for management requests, the verified JWT `tenantId` claim. No tenant sets an empty value, so a query without tenant context returns nothing.

Cross-tenant jobs: the sweeper runs in `SystemScope` (a thread-local flag, not a tenant value, so a header cannot enable it), which sets `app.system_scope = on`; the policy lets such a transaction see all rows.

`TransactionConsumer` now binds the tenant before the duplicate check, so even that read runs in the event's scope.

## Consequences
- **RLS is only enforced when the application connects as a role that is not a superuser and has no `BYPASSRLS`.** The local compose user is a superuser, so RLS is a no-op there; production must use a normal role. The setting can be turned off with `reconguard.tenancy.rls.enabled=false`.
- Future data migrations on these tables must first run `SELECT set_config('app.system_scope', 'on', true);` because of FORCE.
- Not covered yet: `reconciliation_failures` and `resolution_suggestions` (the AI worker also writes them and does not set the tenant), `tenants`, `known_issues`, `dead_letter_events`. Covering them needs the same dialect in the AI worker.
- Test `TenantRowLevelSecurityIT` (Testcontainers) proves the policies; it needs Docker and was not run when this was written. `TenantRlsJpaDialectTest` covers the settings without a database.
