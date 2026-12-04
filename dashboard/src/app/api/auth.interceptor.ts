import { HttpInterceptorFn } from '@angular/common/http';

/** Dev only: attaches a bearer JWT kept in sessionStorage under "rg.token" (never persisted in code). */
export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const token = sessionStorage.getItem('rg.token');
  return token ? next(req.clone({ setHeaders: { Authorization: `Bearer ${token}` } })) : next(req);
};
