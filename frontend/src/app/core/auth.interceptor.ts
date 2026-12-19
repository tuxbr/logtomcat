import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, throwError } from 'rxjs';
import { AuthService } from './auth.service';

/**
 * Um 401 fora de /api/auth/* significa sessão expirada ou usuário desativado:
 * limpa o usuário e volta para o login. O backend nunca repassa 401 dos agentes (vira 502).
 * Um 403 PASSWORD_CHANGE_REQUIRED (usuário marcado com a sessão aberta) leva para a troca de senha.
 */
export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const auth = inject(AuthService);
  const router = inject(Router);
  return next(req).pipe(
    catchError((err: unknown) => {
      if (err instanceof HttpErrorResponse && err.status === 401 && !req.url.startsWith('/api/auth/')) {
        auth.clear();
        void router.navigateByUrl('/login');
      }
      if (err instanceof HttpErrorResponse && err.status === 403 && err.error?.error === 'PASSWORD_CHANGE_REQUIRED') {
        auth.user.update((u) => u && { ...u, mustChangePassword: true });
        void router.navigateByUrl('/trocar-senha');
      }
      return throwError(() => err);
    }),
  );
};
