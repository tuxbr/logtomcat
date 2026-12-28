import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { AuthService } from '../core/auth.service';
import { ChangePasswordComponent } from './change-password.component';

describe('ChangePasswordComponent', () => {
  async function setup(mustChangePassword: boolean, voltar?: string) {
    TestBed.configureTestingModule({
      imports: [ChangePasswordComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        {
          provide: ActivatedRoute,
          useValue: { snapshot: { queryParamMap: convertToParamMap(voltar === undefined ? {} : { voltar }) } },
        },
      ],
    });
    TestBed.inject(AuthService).user.set({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword, tutorialSeen: true });
    const nav = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    const fixture = TestBed.createComponent(ChangePasswordComponent);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    const type = async (name: string, v: string) => {
      const input = el.querySelector(`input[name=${name}]`) as HTMLInputElement;
      input.value = v;
      input.dispatchEvent(new Event('input'));
      await fixture.whenStable();
    };
    const fill = async (current: string, next: string, confirm = next) => {
      await type('currentPassword', current);
      await type('newPassword', next);
      await type('confirm', confirm);
    };
    const submitBtn = () => el.querySelector('button[type=submit]') as HTMLButtonElement;
    const submit = () => el.querySelector('form')!.dispatchEvent(new Event('submit'));
    const button = (text: string) =>
      Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === text) as HTMLButtonElement | undefined;
    return { fixture, el, fill, submitBtn, submit, button, nav, http: TestBed.inject(HttpTestingController) };
  }

  afterEach(() => TestBed.inject(HttpTestingController).verify());

  it('botão desabilitado até senha atual, nova (≥ 8) e confirmação iguais', async () => {
    const { fill, submitBtn } = await setup(true);
    expect(submitBtn().disabled).toBe(true);
    await fill('senha123', 'curta12');
    expect(submitBtn().disabled).toBe(true);
    await fill('senha123', 'outrasenha1', 'outrasenha2');
    expect(submitBtn().disabled).toBe(true);
    await fill('senha123', 'outrasenha1');
    expect(submitBtn().disabled).toBe(false);
  });

  it('confirmação diferente mostra "As senhas não conferem."', async () => {
    const { fill, el } = await setup(true);
    await fill('senha123', 'outrasenha1', 'outra');
    expect(el.textContent).toContain('As senhas não conferem.');
  });

  it('sucesso navega para /', async () => {
    const { fixture, fill, submit, http, nav } = await setup(true);
    await fill('senha123', 'outrasenha1');
    submit();
    const req = http.expectOne('/api/auth/password');
    expect(req.request.body).toEqual({ currentPassword: 'senha123', newPassword: 'outrasenha1' });
    req.flush(null, { status: 204, statusText: 'No Content' });
    await fixture.whenStable();
    expect(nav).toHaveBeenCalledWith('/');
  });

  for (const [code, text] of [
    ['INVALID_CURRENT_PASSWORD', 'Senha atual incorreta.'],
    ['SAME_PASSWORD', 'A nova senha precisa ser diferente da atual.'],
    ['OUTRO', 'Não foi possível trocar a senha. Tente novamente.'],
  ]) {
    it(`erro ${code} mostra "${text}"`, async () => {
      const { fixture, fill, submit, http, el, nav } = await setup(true);
      await fill('senha123', 'outrasenha1');
      submit();
      http.expectOne('/api/auth/password').flush({ error: code }, { status: 400, statusText: 'Bad Request' });
      await fixture.whenStable();
      expect(el.querySelector('[role=alert]')?.textContent).toContain(text);
      expect(nav).not.toHaveBeenCalled();
    });
  }

  it('marcado: mostra texto obrigatório e Sair; Sair faz logout e vai para /login', async () => {
    const { fixture, el, button, http, nav } = await setup(true);
    expect(el.textContent).toContain('Defina uma nova senha para continuar.');
    expect(button('Cancelar')).toBeUndefined();
    button('Sair')!.click();
    http.expectOne('/api/auth/logout').flush(null, { status: 204, statusText: 'No Content' });
    await fixture.whenStable();
    expect(nav).toHaveBeenCalledWith('/login');
  });

  it('não marcado: mostra texto voluntário e Cancelar volta para o voltar', async () => {
    const { el, button, nav } = await setup(false, '/admin/grupos');
    expect(el.textContent).toContain('Escolha uma nova senha.');
    expect(button('Sair')).toBeUndefined();
    button('Cancelar')!.click();
    expect(nav).toHaveBeenCalledWith('/admin/grupos');
  });

  for (const voltar of [undefined, 'https://x', '//x.com']) {
    it(`Cancelar com voltar=${voltar} vai para /`, async () => {
      const { button, nav } = await setup(false, voltar);
      button('Cancelar')!.click();
      expect(nav).toHaveBeenCalledWith('/');
    });
  }
});
