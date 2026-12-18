import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from './auth.service';

export const authGuard: CanActivateFn = () =>
  inject(AuthService).user() ? true : inject(Router).parseUrl('/login');

export const adminGuard: CanActivateFn = () =>
  inject(AuthService).isAdmin() ? true : inject(Router).parseUrl('/');

/** Impede abrir a tela de login com uma sessão ativa. */
export const anonymousGuard: CanActivateFn = () =>
  inject(AuthService).user() ? inject(Router).parseUrl('/') : true;
