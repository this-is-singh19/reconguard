# 0045 Keycloak identity provider (G5.4)

Status: accepted. Replaces the earlier "custom Spring Authorization Server" idea.

The management API is a JWT resource server (D1/D4). Default stays HS256 with `RECONGUARD_JWT_SECRET`, so dev and tests are
unchanged. Keycloak is opt-in:

- `compose.yaml` service `keycloak` (profile `idp`, port 8180, `start-dev --import-realm`):
  `docker compose --profile idp up -d keycloak`. Admin console login `admin`/`admin` (override `KEYCLOAK_ADMIN*`). Dev only.
- Realm export committed at `config/keycloak/reconguard-realm.json`: realm `reconguard`, public client `reconguard-api`
  (password grant enabled for dev/curl), realm roles `RECON_VIEWER` / `RECON_ADMIN` (match `Roles`), two mappers
  (user attribute `tenantId` -> claim `tenantId`; realm roles -> claim `roles`), unmanaged user attributes enabled so
  `tenantId` survives import. Sample users, password `dev-password`: `acme-admin`, `acme-viewer`, `globex-admin`,
  `globex-viewer` (tenant = `acme` / `globex`).
- Engine config: `reconguard.security.jwt.issuer-uri` (env `RECONGUARD_JWT_ISSUER_URI`) and optional `jwk-set-uri`.
  When either is set, tokens are verified with RS256 via JWKS (default `<issuer>/protocol/openid-connect/certs`, fetched
  lazily) plus issuer validation, and the HS256 secret is ignored. Profile `keycloak` pre-sets the issuer to
  `http://localhost:8180/realms/reconguard`.
- Converter: authorities from the `roles` claim; falls back to Keycloak's `realm_access.roles`. Tenant from `tenantId`
  claim only (`AuthenticatedTenant`), unchanged.

Try it:
```bash
docker compose --profile idp up -d keycloak
SPRING_PROFILES_ACTIVE=keycloak ./gradlew :reconciliation-engine:bootRun
TOKEN=$(curl -s -d client_id=reconguard-api -d grant_type=password -d username=acme-admin -d password=dev-password \
  http://localhost:8180/realms/reconguard/protocol/openid-connect/token | jq -r .access_token)
```

Not done: production hardening (HTTPS, external DB, no password grant, rotated admin credentials), service accounts,
ingestion-service (uses HMAC, not JWT). Not validated against a running Keycloak (no Docker in the implementing session).
