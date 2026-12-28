import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Router, provideRouter } from '@angular/router';
import { APP_VERSION } from '../core/version';
import { LoginComponent } from './login.component';

describe('LoginComponent', () => {
  async function setup() {
    TestBed.configureTestingModule({
      imports: [LoginComponent],
      providers: [provideZonelessChangeDetection(), provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
    });
    const fixture = TestBed.createComponent(LoginComponent);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    const type = (name: string, v: string) => {
      const input = el.querySelector(`input[name=${name}]`) as HTMLInputElement;
      input.value = v;
      input.dispatchEvent(new Event('input'));
    };
    return { fixture, el, type, http: TestBed.inject(HttpTestingController) };
  }

  it('mostra "Usuário ou senha inválidos" em 401', async () => {
    const { fixture, el, type, http } = await setup();
    type('username', 'ana');
    type('password', 'errada123');
    await fixture.whenStable();
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    http.expectOne('/api/auth/login').flush(null, { status: 401, statusText: 'Unauthorized' });
    await fixture.whenStable();
    expect(el.querySelector('[role=alert]')?.textContent).toContain('Usuário ou senha inválidos');
  });

  it('login ok navega para /', async () => {
    const { fixture, el, type, http } = await setup();
    const nav = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    type('username', 'ana');
    type('password', 'certa1234');
    await fixture.whenStable();
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    http.expectOne('/api/auth/login').flush({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: false, tutorialSeen: true });
    expect(nav).toHaveBeenCalledWith('/');
  });

  it('mostra a versão do painel', async () => {
    const { el } = await setup();
    expect(el.querySelector('.version')?.textContent).toBe(`Versão ${APP_VERSION}`);
  });

  it('botão desabilitado sem usuário e senha', async () => {
    const { el } = await setup();
    expect((el.querySelector('button[type=submit]') as HTMLButtonElement).disabled).toBe(true);
  });
});
