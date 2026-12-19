export const environment = {
  // Management API (reconciliation-engine). CORS there allows http://localhost:4200 only.
  apiBaseUrl: 'http://localhost:8080/api/v1',
  // Dev only: Keycloak realm `reconguard` (docker compose --profile idp up -d keycloak). Password grant, public client.
  keycloakTokenUrl: 'http://localhost:8180/realms/reconguard/protocol/openid-connect/token',
  keycloakClientId: 'reconguard-api',
};
