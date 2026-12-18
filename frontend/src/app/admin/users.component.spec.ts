import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { PROMPT } from '../core/dialogs';
import { AppUserRow } from '../core/models';
import { UsersComponent } from './users.component';

type C = UsersComponent & Record<string, any>;

const LIST: AppUserRow[] = [
  { id: 1, username: 'admin', role: 'ADMIN', active: true },
  { id: 2, username: 'ana', role: 'LEITOR', active: true },
];

describe('UsersComponent', () => {
  let http: HttpTestingController;
  let promptAnswer: string | null;

  async function setup() {
    promptAnswer = null;
    TestBed.configureTestingModule({
      imports: [UsersComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: PROMPT, useValue: () => promptAnswer },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(UsersComponent);
    fixture.detectChanges();
    http.expectOne('/api/users').flush(LIST);
    await fixture.whenStable();
    return { fixture, c: fixture.componentInstance as C, el: fixture.nativeElement as HTMLElement };
  }

  afterEach(() => http.verify());

  it('lista usuários', async () => {
    const { el } = await setup();
    expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(2);
    expect(el.textContent).toContain('ana');
  });

  it('cria usuário com papel e senha mínima de 8', async () => {
    const { fixture, c } = await setup();
    c['newUsername'].set('joao');
    c['newPassword'].set('1234567');
    c['newRole'].set('ADMIN');
    expect(c['canCreate']()).toBe(false);
    c['newPassword'].set('12345678');
    expect(c['canCreate']()).toBe(true);

    c['create']();
    const req = http.expectOne('/api/users');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ username: 'joao', password: '12345678', role: 'ADMIN' });
    req.flush({ id: 3, username: 'joao', role: 'ADMIN', active: true });
    http.expectOne('/api/users').flush(LIST);
    await fixture.whenStable();
    expect(c['newUsername']()).toBe('');
    expect(c['newPassword']()).toBe('');
  });

  it('mostra erro 409 como "Usuário já existe"', async () => {
    const { fixture, c, el } = await setup();
    c['newUsername'].set('ana');
    c['newPassword'].set('12345678');
    c['create']();
    http.expectOne('/api/users').flush({ error: 'USERNAME_TAKEN' }, { status: 409, statusText: 'Conflict' });
    await fixture.whenStable();
    expect(el.textContent).toContain('Usuário já existe');
  });

  it('ativa/desativa e redefine senha', async () => {
    const { fixture, c, el } = await setup();
    c['toggleActive'](LIST[1]);
    const put = http.expectOne('/api/users/2');
    expect(put.request.method).toBe('PUT');
    expect(put.request.body).toEqual({ role: 'LEITOR', active: false });
    put.flush({ ...LIST[1], active: false });
    http.expectOne('/api/users').flush(LIST);

    promptAnswer = 'curta';
    c['resetPassword'](LIST[1]);
    http.expectNone('/api/users/2/password');
    await fixture.whenStable();
    expect(el.textContent).toContain('A senha precisa ter pelo menos 8 caracteres');

    promptAnswer = 'novaSenha123';
    c['resetPassword'](LIST[1]);
    const post = http.expectOne('/api/users/2/password');
    expect(post.request.body).toEqual({ password: 'novaSenha123' });
    post.flush(null, { status: 204, statusText: 'No Content' });
    await fixture.whenStable();
    expect(el.textContent).toContain('Senha de ana redefinida');

    promptAnswer = null; // cancelado
    c['resetPassword'](LIST[1]);
    http.expectNone('/api/users/2/password');
  });

  it('não permite desativar a si mesmo (mensagem do backend)', async () => {
    const { fixture, c, el } = await setup();
    c['toggleActive'](LIST[0]);
    http
      .expectOne('/api/users/1')
      .flush({ error: 'CANNOT_CHANGE_SELF' }, { status: 400, statusText: 'Bad Request' });
    http.expectOne('/api/users').flush(LIST); // recarrega para desfazer a mudança visual
    await fixture.whenStable();
    expect(el.textContent).toContain('Você não pode desativar nem rebaixar a si mesmo');
  });

  it('muda o papel', async () => {
    const { c } = await setup();
    c['changeRole'](LIST[1], 'ADMIN');
    const put = http.expectOne('/api/users/2');
    expect(put.request.body).toEqual({ role: 'ADMIN', active: true });
    put.flush({ ...LIST[1], role: 'ADMIN' });
    http.expectOne('/api/users').flush(LIST);
  });
});
