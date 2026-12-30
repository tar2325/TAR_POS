import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, throwError } from 'rxjs';
import { AuthService } from '../services/auth.service';
import { PRINTER_AGENT_URL } from '../utils/printer-url.util';

export const authInterceptor: HttpInterceptorFn = (req, next) => {
  // โปรแกรมช่วยพิมพ์ไม่ใช่ API ของเรา ห้ามส่ง token ไปให้
  if (req.url.startsWith(PRINTER_AGENT_URL)) return next(req);

  const authService = inject(AuthService);
  const token = authService.accessToken();
  const isMockToken = token?.startsWith('mock-token-') ?? false;

  const authReq = !token || isMockToken || req.url.includes('/auth/login')
    ? req
    : req.clone({ setHeaders: { Authorization: `Bearer ${token}` } });

  return next(authReq).pipe(
    catchError((error: unknown) => {
      if (
        error instanceof HttpErrorResponse &&
        error.status === 401 &&
        !isMockToken &&
        !req.url.includes('/auth/login')
      ) {
        authService.logout();
      }
      return throwError(() => error);
    }),
  );
};
