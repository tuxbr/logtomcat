import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { firstValueFrom } from 'rxjs';
import { AuthService } from './auth.service';

describe('AuthService', () => {
  let service: AuthService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideZonelessChangeDetection(), provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(AuthService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('login guarda o usuário', async () => {
    const result = firstValueFrom(service.login('ana', 'segredo123'));
    const req = http.expectOne('/api/auth/login');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ username: 'ana', password: 'segredo123' });
    req.flush({ username: 'ana', role: 'LEITOR', profiles: [] });

    expect(await result).toEqual({ username: 'ana', role: 'LEITOR', profiles: [] });
    expect(service.user()).toEqual({ username: 'ana', role: 'LEITOR', profiles: [] });
    expect(service.isAdmin()).toBe(false);
  });

  it('loadMe com 401 deixa user null', async () => {
    service.user.set({ username: 'velho', role: 'ADMIN', profiles: [] });
    const done = service.loadMe();
    http.expectOne('/api/auth/me').flush(null, { status: 401, statusText: 'Unauthorized' });
    await done;
    expect(service.user()).toBeNull();
  });

  it('loadMe com sessão válida carrega o usuário', async () => {
    const done = service.loadMe();
    http.expectOne('/api/auth/me').flush({ username: 'root', role: 'ADMIN', profiles: [] });
    await done;
    expect(service.user()).toEqual({ username: 'root', role: 'ADMIN', profiles: [] });
    expect(service.isAdmin()).toBe(true);
  });

  it('logout limpa o usuário mesmo se a chamada falhar', async () => {
    service.user.set({ username: 'ana', role: 'LEITOR', profiles: [] });
    const done = firstValueFrom(service.logout(), { defaultValue: undefined }).catch(() => undefined);
    http.expectOne('/api/auth/logout').flush(null, { status: 500, statusText: 'Erro' });
    await done;
    expect(service.user()).toBeNull();
  });
});
