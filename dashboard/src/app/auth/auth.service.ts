import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable, map, tap } from 'rxjs';
import { environment } from '../api/environment';

/** sessionStorage key read by the auth interceptor. Dev only: the token is never persisted beyond the tab session. */
export const TOKEN_KEY = 'rg.token';

export interface TokenResponse {
  access_token: string;
  expires_in?: number;
  token_type?: string;
}

/** Password-grant login against Keycloak (dev). Stores the access token in sessionStorage. */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);

  login(username: string, password: string): Observable<void> {
    const body = new HttpParams()
      .set('grant_type', 'password')
      .set('client_id', environment.keycloakClientId)
      .set('username', username)
      .set('password', password);
    return this.http
      .post<TokenResponse>(environment.keycloakTokenUrl, body.toString(), {
        headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      })
      .pipe(
        tap(t => sessionStorage.setItem(TOKEN_KEY, t.access_token)),
        map(() => undefined),
      );
  }

  logout(): void {
    sessionStorage.removeItem(TOKEN_KEY);
  }

  isLoggedIn(): boolean {
    return !!sessionStorage.getItem(TOKEN_KEY);
  }
}
