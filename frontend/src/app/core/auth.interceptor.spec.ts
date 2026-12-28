import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Router, provideRouter } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { AuthService } from './auth.service';
import { authInterceptor } from './auth.interceptor';

describe('authInterceptor', () => {
  let http: HttpClient;
  let ctrl: HttpTestingController;
  let auth: AuthService;
  let router: Router;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideZonelessChangeDetection(),
        provideRouter([]),
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
      ],
    });
    http = TestBed.inject(HttpClient);
    ctrl = TestBed.inject(HttpTestingController);
    auth = TestBed.inject(AuthService);
    router = TestBed.inject(Router);
    auth.user.set({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: false, tutorialSeen: true });
  });

  afterEach(() => ctrl.verify());

  it('401 fora de /api/auth limpa o usuário e vai para /login', async () => {
    const nav = vi.spyOn(router, 'navigateByUrl').mockResolvedValue(true);
    const call = firstValueFrom(http.get('/api/servers')).catch((e) => e);
    ctrl.expectOne('/api/servers').flush(null, { status: 401, statusText: 'Unauthorized' });
    const err = await call;
    expect(err.status).toBe(401);
    expect(auth.user()).toBeNull();
    expect(nav).toHaveBeenCalledWith('/login');
  });

  it('401 em /api/auth/login não desloga nem navega', async () => {
    const nav = vi.spyOn(router, 'navigateByUrl').mockResolvedValue(true);
    const call = firstValueFrom(http.post('/api/auth/login', {})).catch((e) => e);
    ctrl.expectOne('/api/auth/login').flush(null, { status: 401, statusText: 'Unauthorized' });
    await call;
    expect(auth.user()).not.toBeNull();
    expect(nav).not.toHaveBeenCalled();
  });

  it('403 PASSWORD_CHANGE_REQUIRED marca o usuário e vai para /trocar-senha', async () => {
    const nav = vi.spyOn(router, 'navigateByUrl').mockResolvedValue(true);
    const call = firstValueFrom(http.get('/api/servers')).catch((e) => e);
    ctrl.expectOne('/api/servers').flush({ error: 'PASSWORD_CHANGE_REQUIRED' }, { status: 403, statusText: 'Forbidden' });
    const err = await call;
    expect(err.status).toBe(403);
    expect(auth.user()?.mustChangePassword).toBe(true);
    expect(nav).toHaveBeenCalledWith('/trocar-senha');
  });

  it('403 comum não redireciona', async () => {
    const nav = vi.spyOn(router, 'navigateByUrl').mockResolvedValue(true);
    const call = firstValueFrom(http.get('/api/users')).catch((e) => e);
    ctrl.expectOne('/api/users').flush({ error: 'FORBIDDEN' }, { status: 403, statusText: 'Forbidden' });
    const err = await call;
    expect(err.status).toBe(403);
    expect(auth.user()?.mustChangePassword).toBe(false);
    expect(nav).not.toHaveBeenCalled();
  });

  it('502 não desloga', async () => {
    const call = firstValueFrom(http.get('/api/servers/1/files')).catch((e) => e);
    ctrl.expectOne('/api/servers/1/files').flush({ error: 'AGENT_UNAVAILABLE' }, { status: 502, statusText: 'Bad Gateway' });
    await call;
    expect(auth.user()).not.toBeNull();
  });
});
