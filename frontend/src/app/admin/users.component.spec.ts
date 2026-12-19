import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { PROMPT } from '../core/dialogs';
import { AppUserRow, Profile } from '../core/models';
import { UsersComponent } from './users.component';

type C = UsersComponent & Record<string, any>;

const LIST: AppUserRow[] = [
  { id: 1, username: 'admin', profiles: [{ id: 1, name: 'Administrador' }], admin: true, active: true, initialAdmin: false },
  { id: 2, username: 'ana', profiles: [], admin: false, active: true, initialAdmin: false },
];

const PROFILES: Profile[] = [
  { id: 1, name: 'Administrador', description: null, system: true, userCount: 1 },
  { id: 2, name: 'Dev', description: null, system: false, userCount: 1 },
];

describe('UsersComponent', () => {
  let http: HttpTestingController;
  let promptAnswer: string | null;

  async function setup(users: AppUserRow[] = LIST) {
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
    http.expectOne('/api/users').flush(users);
    http.expectOne('/api/profiles').flush(PROFILES);
    await fixture.whenStable();
    return { fixture, c: fixture.componentInstance as C, el: fixture.nativeElement as HTMLElement };
  }

  afterEach(() => http.verify());

  it('lista usuários', async () => {
    const { el } = await setup();
    expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(2);
    expect(el.textContent).toContain('ana');
  });

  it('cria usuário com perfis', async () => {
    const { fixture, c } = await setup();
    c['newUsername'].set('joao');
    c['newPassword'].set('12345678');
    c['newProfileIds'].set([1, 2]);
    c['create']();
    const req = http.expectOne('/api/users');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ username: 'joao', password: '12345678', profileIds: [1, 2] });
    req.flush({ id: 3, username: 'joao', profiles: [], admin: false, active: true, initialAdmin: false });
    http.expectOne('/api/users').flush(LIST);
    await fixture.whenStable();
    expect(c['newProfileIds']()).toEqual([]);
  });

  it('lista perfis unidos', async () => {
    const two: AppUserRow[] = [
      { id: 1, username: 'admin', profiles: [{ id: 1, name: 'Administrador' }, { id: 2, name: 'Dev' }], admin: true, active: true, initialAdmin: false },
    ];
    const { el } = await setup(two);
    const text = el.querySelector('tr.mat-mdc-row')?.textContent ?? '';
    expect(text.split('Administrador · Dev').length - 1).toBe(1);
  });

  it('altera perfis da linha uma vez, ao fechar, e só se mudou', async () => {
    const { fixture, c } = await setup();
    c['rowClosed'](LIST[1], false); // sem seleção pendente: nada a enviar
    http.expectNone('/api/users/2');
    c['rowSelect'](LIST[1], [2]);
    c['rowClosed'](LIST[1], true); // abrir não envia
    http.expectNone('/api/users/2');
    c['rowClosed'](LIST[1], false);
    const put = http.expectOne('/api/users/2');
    expect(put.request.body).toEqual({ profileIds: [2] });
    put.flush({ ...LIST[1] });
    http.expectOne('/api/users').flush(LIST);
    await fixture.whenStable();
    c['rowSelect'](LIST[1], []); // igual ao atual: não envia
    c['rowClosed'](LIST[1], false);
    http.expectNone('/api/users/2');
  });

  it('mostra erro LAST_ADMIN e recarrega', async () => {
    const { fixture, c, el } = await setup();
    c['rowSelect'](LIST[0], []);
    c['rowClosed'](LIST[0], false);
    http.expectOne('/api/users/1').flush({ error: 'LAST_ADMIN' }, { status: 409, statusText: 'Conflict' });
    http.expectOne('/api/users').flush(LIST);
    await fixture.whenStable();
    expect(el.textContent).toContain('É preciso manter pelo menos um administrador ativo.');
  });

  it('cria usuário sem perfis e senha mínima de 8', async () => {
    const { fixture, c } = await setup();
    c['newUsername'].set('joao');
    c['newPassword'].set('1234567');
    expect(c['canCreate']()).toBe(false);
    c['newPassword'].set('12345678');
    expect(c['canCreate']()).toBe(true);

    c['create']();
    const req = http.expectOne('/api/users');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ username: 'joao', password: '12345678', profileIds: [] });
    req.flush({ id: 3, username: 'joao', profiles: [], admin: false, active: true, initialAdmin: false });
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
    expect(put.request.body).toEqual({ active: false });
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

  it('usuário inicial tem Administrador e desativar travados', async () => {
    const inicial: AppUserRow[] = [
      { id: 1, username: 'root', profiles: [{ id: 1, name: 'Administrador' }], admin: true, active: true, initialAdmin: true },
      { id: 2, username: 'ana', profiles: [], admin: false, active: true, initialAdmin: false },
    ];
    const { fixture, c, el } = await setup(inicial);
    fixture.detectChanges();
    await fixture.whenStable();
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows[0].textContent).toContain('Inicial');
    expect(rows[1].textContent).not.toContain('Inicial');
    const desativar = (row: Element) =>
      Array.from(row.querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Desativar') as HTMLButtonElement;
    expect(desativar(rows[0]).disabled).toBe(true);
    expect(desativar(rows[1]).disabled).toBe(false);
    expect(c['systemLocked'](inicial[0], PROFILES[0])).toBe(true);
    expect(c['systemLocked'](inicial[1], PROFILES[0])).toBe(false);
  });

  it('mostra erro INITIAL_ADMIN', async () => {
    const { fixture, c, el } = await setup();
    c['toggleActive'](LIST[0]);
    http.expectOne('/api/users/1').flush({ error: 'INITIAL_ADMIN' }, { status: 409, statusText: 'Conflict' });
    http.expectOne('/api/users').flush(LIST);
    await fixture.whenStable();
    expect(el.textContent).toContain('O administrador inicial não pode perder o perfil Administrador nem ser desativado.');
  });
});
