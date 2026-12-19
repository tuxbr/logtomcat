import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { AuthService } from './auth.service';
import { adminGuard, authGuard } from './auth.guard';

describe('guards', () => {
  let auth: AuthService;
  let router: Router;
  const route = {} as ActivatedRouteSnapshot;
  const state = { url: '/admin/usuarios' } as RouterStateSnapshot;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideZonelessChangeDetection(), provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    auth = TestBed.inject(AuthService);
    router = TestBed.inject(Router);
  });

  const run = (guard: typeof authGuard) => TestBed.runInInjectionContext(() => guard(route, state));

  it('authGuard redireciona para /login sem usuário', () => {
    const result = run(authGuard);
    expect(result instanceof UrlTree).toBe(true);
    expect(router.serializeUrl(result as UrlTree)).toBe('/login');
  });

  it('authGuard libera usuário logado', () => {
    auth.user.set({ username: 'ana', role: 'LEITOR', profiles: [] });
    expect(run(authGuard)).toBe(true);
  });

  it('adminGuard bloqueia LEITOR', () => {
    auth.user.set({ username: 'ana', role: 'LEITOR', profiles: [] });
    const result = run(adminGuard);
    expect(result instanceof UrlTree).toBe(true);
    expect(router.serializeUrl(result as UrlTree)).toBe('/');
  });

  it('adminGuard libera ADMIN', () => {
    auth.user.set({ username: 'root', role: 'ADMIN', profiles: [] });
    expect(run(adminGuard)).toBe(true);
  });
});
