import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { AuthService } from './auth.service';
import { adminGuard, authGuard, passwordChangeGuard } from './auth.guard';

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
    auth.user.set({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: false, tutorialSeen: true });
    expect(run(authGuard)).toBe(true);
  });

  it('authGuard manda marcado para /trocar-senha', () => {
    auth.user.set({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: true, tutorialSeen: true });
    const result = run(authGuard);
    expect(result instanceof UrlTree).toBe(true);
    expect(router.serializeUrl(result as UrlTree)).toBe('/trocar-senha');
  });

  it('passwordChangeGuard manda quem não está logado para /login', () => {
    const result = run(passwordChangeGuard);
    expect(result instanceof UrlTree).toBe(true);
    expect(router.serializeUrl(result as UrlTree)).toBe('/login');
  });

  it('passwordChangeGuard libera logado, marcado ou não', () => {
    auth.user.set({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: false, tutorialSeen: true });
    expect(run(passwordChangeGuard)).toBe(true);
    auth.user.set({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: true, tutorialSeen: true });
    expect(run(passwordChangeGuard)).toBe(true);
  });

  it('adminGuard bloqueia LEITOR', () => {
    auth.user.set({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: false, tutorialSeen: true });
    const result = run(adminGuard);
    expect(result instanceof UrlTree).toBe(true);
    expect(router.serializeUrl(result as UrlTree)).toBe('/');
  });

  it('adminGuard libera ADMIN', () => {
    auth.user.set({ username: 'root', role: 'ADMIN', profiles: [], mustChangePassword: false, tutorialSeen: true });
    expect(run(adminGuard)).toBe(true);
  });
});
