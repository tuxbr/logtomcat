import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from './auth.service';

/** Exige sessão; quem precisa trocar a senha vai para a tela de troca. */
export const authGuard: CanActivateFn = () => {
  const user = inject(AuthService).user();
  if (!user) return inject(Router).parseUrl('/login');
  return user.mustChangePassword ? inject(Router).parseUrl('/trocar-senha') : true;
};

/** Tela de troca de senha: qualquer usuário logado (troca obrigatória ou voluntária). */
export const passwordChangeGuard: CanActivateFn = () =>
  inject(AuthService).user() ? true : inject(Router).parseUrl('/login');

export const adminGuard: CanActivateFn = () =>
  inject(AuthService).isAdmin() ? true : inject(Router).parseUrl('/');

/** Impede abrir a tela de login com uma sessão ativa. */
export const anonymousGuard: CanActivateFn = () =>
  inject(AuthService).user() ? inject(Router).parseUrl('/') : true;
