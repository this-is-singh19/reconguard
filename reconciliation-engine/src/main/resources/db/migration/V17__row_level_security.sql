-- G1.7: Postgres row-level security as defence in depth on top of the repository tenant filter.
--
-- The engine sets two transaction-local settings at the start of every JPA transaction (TenantRlsJpaDialect):
--   app.tenant_id     the tenant of the event / the JWT tenantId claim ('' when there is none: matches no row)
--   app.system_scope  'on' only for the cross-tenant sweeper (SystemScope)
--
-- IMPORTANT: Postgres superusers and roles with BYPASSRLS ignore every policy. The local compose user is a
-- superuser, so RLS is only enforced when the application connects as a normal role (production). FORCE makes
-- the policies apply to the table owner too. Consequence: any future data migration touching these tables must first run
--   SELECT set_config('app.system_scope', 'on', true);
--
-- Not covered here: reconciliation_failures and resolution_suggestions (also written by the AI worker, which does not
-- set the tenant yet), known_issues (global), tenants and dead_letter_events (written without a tenant).

ALTER TABLE transactions ENABLE ROW LEVEL SECURITY;
ALTER TABLE transactions FORCE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS tenant_isolation ON transactions;
CREATE POLICY tenant_isolation ON transactions
    USING (tenant_id = current_setting('app.tenant_id', true) OR current_setting('app.system_scope', true) = 'on')
    WITH CHECK (tenant_id = current_setting('app.tenant_id', true) OR current_setting('app.system_scope', true) = 'on');

ALTER TABLE pending_legs ENABLE ROW LEVEL SECURITY;
ALTER TABLE pending_legs FORCE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS tenant_isolation ON pending_legs;
CREATE POLICY tenant_isolation ON pending_legs
    USING (tenant_id = current_setting('app.tenant_id', true) OR current_setting('app.system_scope', true) = 'on')
    WITH CHECK (tenant_id = current_setting('app.tenant_id', true) OR current_setting('app.system_scope', true) = 'on');

ALTER TABLE match_groups ENABLE ROW LEVEL SECURITY;
ALTER TABLE match_groups FORCE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS tenant_isolation ON match_groups;
CREATE POLICY tenant_isolation ON match_groups
    USING (tenant_id = current_setting('app.tenant_id', true) OR current_setting('app.system_scope', true) = 'on')
    WITH CHECK (tenant_id = current_setting('app.tenant_id', true) OR current_setting('app.system_scope', true) = 'on');

ALTER TABLE inbox_messages ENABLE ROW LEVEL SECURITY;
ALTER TABLE inbox_messages FORCE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS tenant_isolation ON inbox_messages;
CREATE POLICY tenant_isolation ON inbox_messages
    USING (tenant_id = current_setting('app.tenant_id', true) OR current_setting('app.system_scope', true) = 'on')
    WITH CHECK (tenant_id = current_setting('app.tenant_id', true) OR current_setting('app.system_scope', true) = 'on');

ALTER TABLE gateway_profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE gateway_profiles FORCE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS tenant_isolation ON gateway_profiles;
CREATE POLICY tenant_isolation ON gateway_profiles
    USING (tenant_id = current_setting('app.tenant_id', true) OR current_setting('app.system_scope', true) = 'on')
    WITH CHECK (tenant_id = current_setting('app.tenant_id', true) OR current_setting('app.system_scope', true) = 'on');
