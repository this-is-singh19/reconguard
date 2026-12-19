import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { AuthService, TOKEN_KEY } from './auth.service';
import { environment } from '../api/environment';

describe('AuthService', () => {
  let auth: AuthService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    auth = TestBed.inject(AuthService);
    http = TestBed.inject(HttpTestingController);
    sessionStorage.clear();
  });

  afterEach(() => http.verify());

  it('password-grants against the configured Keycloak token URL and stores the access token', () => {
    let done = false;
    auth.login('acme-admin', 'dev-password').subscribe(() => (done = true));
    const req = http.expectOne(environment.keycloakTokenUrl);
    expect(req.request.method).toBe('POST');
    expect(req.request.headers.get('Content-Type')).toBe('application/x-www-form-urlencoded');
    const form = new URLSearchParams(req.request.body as string);
    expect(form.get('grant_type')).toBe('password');
    expect(form.get('client_id')).toBe('reconguard-api');
    expect(form.get('username')).toBe('acme-admin');
    expect(form.get('password')).toBe('dev-password');
    req.flush({ access_token: 'tok-1', token_type: 'Bearer' });
    expect(done).toBe(true);
    expect(sessionStorage.getItem(TOKEN_KEY)).toBe('tok-1');
    expect(auth.isLoggedIn()).toBe(true);
  });

  it('does not store a token when login fails', () => {
    let error: { status: number } | undefined;
    auth.login('acme-admin', 'wrong').subscribe({ error: e => (error = e) });
    http.expectOne(environment.keycloakTokenUrl).flush({ error: 'invalid_grant' }, { status: 401, statusText: 'Unauthorized' });
    expect(error?.status).toBe(401);
    expect(sessionStorage.getItem(TOKEN_KEY)).toBeNull();
    expect(auth.isLoggedIn()).toBe(false);
  });

  it('logout clears the stored token', () => {
    sessionStorage.setItem(TOKEN_KEY, 'tok-1');
    auth.logout();
    expect(sessionStorage.getItem(TOKEN_KEY)).toBeNull();
    expect(auth.isLoggedIn()).toBe(false);
  });
});
