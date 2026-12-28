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
    req.flush({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: false, tutorialSeen: true });

    expect(await result).toEqual({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: false, tutorialSeen: true });
    expect(service.user()).toEqual({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: false, tutorialSeen: true });
    expect(service.isAdmin()).toBe(false);
  });

  it('loadMe com 401 deixa user null', async () => {
    service.user.set({ username: 'velho', role: 'ADMIN', profiles: [], mustChangePassword: false, tutorialSeen: true });
    const done = service.loadMe();
    http.expectOne('/api/auth/me').flush(null, { status: 401, statusText: 'Unauthorized' });
    await done;
    expect(service.user()).toBeNull();
  });

  it('loadMe com sessão válida carrega o usuário', async () => {
    const done = service.loadMe();
    http.expectOne('/api/auth/me').flush({ username: 'root', role: 'ADMIN', profiles: [], mustChangePassword: false, tutorialSeen: true });
    await done;
    expect(service.user()).toEqual({ username: 'root', role: 'ADMIN', profiles: [], mustChangePassword: false, tutorialSeen: true });
    expect(service.isAdmin()).toBe(true);
  });

  it('changePassword posta e limpa a marca', async () => {
    service.user.set({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: true, tutorialSeen: true });
    const done = firstValueFrom(service.changePassword('senha123', 'outrasenha1'), { defaultValue: undefined });
    const req = http.expectOne('/api/auth/password');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ currentPassword: 'senha123', newPassword: 'outrasenha1' });
    req.flush(null, { status: 204, statusText: 'No Content' });
    await done;
    expect(service.user()?.mustChangePassword).toBe(false);
  });

  it('changePassword com erro mantém a marca', async () => {
    service.user.set({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: true, tutorialSeen: true });
    const done = firstValueFrom(service.changePassword('errada99', 'outrasenha1')).catch((e) => e);
    http.expectOne('/api/auth/password').flush({ error: 'INVALID_CURRENT_PASSWORD' }, { status: 400, statusText: 'Bad Request' });
    await done;
    expect(service.user()?.mustChangePassword).toBe(true);
  });

  describe('consumeLogin', () => {
    const ANA = { username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: false, tutorialSeen: true };

    function login() {
      service.login('ana', 'segredo123').subscribe();
      http.expectOne('/api/auth/login').flush(ANA);
    }

    it('é falso sem login, inclusive ao recarregar a sessão', async () => {
      expect(service.consumeLogin()).toBe(false);
      const done = service.loadMe();
      http.expectOne('/api/auth/me').flush(ANA);
      await done;
      expect(service.consumeLogin()).toBe(false);
    });

    it('é verdadeiro uma única vez após o login', () => {
      login();
      expect(service.consumeLogin()).toBe(true);
      expect(service.consumeLogin()).toBe(false);
    });

    it('logout e clear zeram', () => {
      login();
      service.logout().subscribe();
      http.expectOne('/api/auth/logout').flush(null);
      expect(service.consumeLogin()).toBe(false);
      login();
      service.clear();
      expect(service.consumeLogin()).toBe(false);
    });

    it('continua valendo depois da troca de senha', () => {
      login();
      service.changePassword('senha123', 'outrasenha1').subscribe();
      http.expectOne('/api/auth/password').flush(null);
      expect(service.consumeLogin()).toBe(true);
    });
  });

  it('logout limpa o usuário mesmo se a chamada falhar', async () => {
    service.user.set({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: false, tutorialSeen: true });
    const done = firstValueFrom(service.logout(), { defaultValue: undefined }).catch(() => undefined);
    http.expectOne('/api/auth/logout').flush(null, { status: 500, statusText: 'Erro' });
    await done;
    expect(service.user()).toBeNull();
  });
});
