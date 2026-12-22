import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { MatDialog } from '@angular/material/dialog';
import { CONFIRM } from '../core/dialogs';
import { of } from 'rxjs';
import { AppUserRow, Profile } from '../core/models';
import { UsersComponent } from './users.component';

type C = UsersComponent & Record<string, any>;

const LIST: AppUserRow[] = [
  { id: 1, username: 'admin', fullName: 'Nome admin', profiles: [{ id: 1, name: 'Administrador' }], admin: true, active: true, initialAdmin: false, mustChangePassword: false },
  { id: 2, username: 'ana', fullName: 'Nome ana', profiles: [], admin: false, active: true, initialAdmin: false, mustChangePassword: false },
];

const PROFILES: Profile[] = [
  { id: 1, name: 'Administrador', description: null, system: true, userCount: 1, active: true },
  { id: 2, name: 'Dev', description: null, system: false, userCount: 1, active: true },
];

describe('UsersComponent', () => {
  let http: HttpTestingController;
  let confirmMsg: string[] = [];
  let confirmAnswer = true;
  let dialogResult: { password: string; mustChangePassword: boolean } | undefined;

  async function setup(users: AppUserRow[] = LIST, profiles: Profile[] = PROFILES) {
    dialogResult = undefined;
    confirmMsg = [];
    confirmAnswer = true;
    TestBed.configureTestingModule({
      imports: [UsersComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: CONFIRM, useValue: (m: string) => (confirmMsg.push(m), confirmAnswer) },
        { provide: MatDialog, useValue: { open: () => ({ afterClosed: () => of(dialogResult) }) } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(UsersComponent);
    fixture.detectChanges();
    http.expectOne('/api/users').flush(users);
    http.expectOne('/api/profiles').flush(profiles);
    await fixture.whenStable();
    return { fixture, c: fixture.componentInstance as C, el: fixture.nativeElement as HTMLElement };
  }

  afterEach(() => http.verify());

  it('lista usuários', async () => {
    const { el } = await setup();
    expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(2);
    expect(el.textContent).toContain('ana');
  });

  it('mostra Login antes de Nome no formulário e na tabela', async () => {
    const { el } = await setup();
    const labels = Array.from(el.querySelectorAll('.new mat-label')).map((l) => l.textContent?.trim());
    expect(labels.slice(0, 2)).toEqual(['Login', 'Nome']);
    const heads = Array.from(el.querySelectorAll('th')).map((h) => h.textContent?.trim());
    expect(heads.slice(0, 2)).toEqual(['Login', 'Nome']);
  });

  it('login é obrigatório para criar', async () => {
    const { c } = await setup();
    c['newFullName'].set('João');
    c['newPassword'].set('12345678');
    expect(c['canCreate']()).toBe(false);
    c['newUsername'].set('joao');
    expect(c['canCreate']()).toBe(true);
  });

  it('cria usuário com perfis', async () => {
    const { fixture, c } = await setup();
    c['newFullName'].set(' João Silva ');
    c['newUsername'].set('joao');
    c['newPassword'].set('12345678');
    c['newProfileIds'].set([1, 2]);
    c['create']();
    const req = http.expectOne('/api/users');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ username: 'joao', fullName: 'João Silva', password: '12345678', profileIds: [1, 2], mustChangePassword: false });
    req.flush({ id: 3, username: 'joao', fullName: 'Nome joao', profiles: [], admin: false, active: true, initialAdmin: false, mustChangePassword: false });
    http.expectOne('/api/users').flush(LIST);
    await fixture.whenStable();
    expect(c['newProfileIds']()).toEqual([]);
  });

  it('nome é obrigatório para criar', async () => {
    const { c } = await setup();
    c['newUsername'].set('joao');
    c['newPassword'].set('12345678');
    c['newFullName'].set('  ');
    expect(c['canCreate']()).toBe(false);
    c['newFullName'].set('João');
    expect(c['canCreate']()).toBe(true);
  });

  it('mostra o nome e salva a troca de nome da linha', async () => {
    const { fixture, el } = await setup();
    const input = el.querySelector('input[aria-label="Nome de ana"]') as HTMLInputElement;
    expect(input.value).toBe('Nome ana');
    input.value = '  Ana Souza ';
    input.dispatchEvent(new Event('change'));
    const put = http.expectOne('/api/users/2');
    expect(put.request.body).toEqual({ fullName: 'Ana Souza' });
    put.flush({ ...LIST[1], fullName: 'Ana Souza' });
    http.expectOne('/api/users').flush(LIST);
    await fixture.whenStable();
  });

  it('nome em branco na linha não salva e volta ao atual', async () => {
    const { fixture, el } = await setup();
    const input = el.querySelector('input[aria-label="Nome de ana"]') as HTMLInputElement;
    input.value = '   ';
    input.dispatchEvent(new Event('change'));
    await fixture.whenStable();
    http.expectNone('/api/users/2');
    expect(input.value).toBe('Nome ana');
    expect(el.textContent).toContain('O nome é obrigatório.');
  });

  it('lista perfis unidos', async () => {
    const two: AppUserRow[] = [
      { id: 1, username: 'admin', fullName: 'Nome admin', profiles: [{ id: 1, name: 'Administrador' }, { id: 2, name: 'Dev' }], admin: true, active: true, initialAdmin: false, mustChangePassword: false },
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
    c['newFullName'].set(' João Silva ');
    c['newUsername'].set('joao');
    c['newPassword'].set('1234567');
    expect(c['canCreate']()).toBe(false);
    c['newPassword'].set('12345678');
    expect(c['canCreate']()).toBe(true);

    c['create']();
    const req = http.expectOne('/api/users');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ username: 'joao', fullName: 'João Silva', password: '12345678', profileIds: [], mustChangePassword: false });
    req.flush({ id: 3, username: 'joao', fullName: 'Nome joao', profiles: [], admin: false, active: true, initialAdmin: false, mustChangePassword: false });
    http.expectOne('/api/users').flush(LIST);
    await fixture.whenStable();
    expect(c['newUsername']()).toBe('');
    expect(c['newPassword']()).toBe('');
  });

  it('mostra erro 409 como "Usuário já existe"', async () => {
    const { fixture, c, el } = await setup();
    c['newFullName'].set('Ana');
    c['newUsername'].set('ana');
    c['newPassword'].set('12345678');
    c['create']();
    http.expectOne('/api/users').flush({ error: 'USERNAME_TAKEN' }, { status: 409, statusText: 'Conflict' });
    await fixture.whenStable();
    expect(el.textContent).toContain('Usuário já existe');
  });

  it('ativa/desativa', async () => {
    const { c } = await setup();
    c['toggleActive'](LIST[1]);
    const put = http.expectOne('/api/users/2');
    expect(put.request.method).toBe('PUT');
    expect(put.request.body).toEqual({ active: false });
    put.flush({ ...LIST[1], active: false });
    http.expectOne('/api/users').flush(LIST);
  });

  it('redefinir senha envia senha e marca do diálogo', async () => {
    const { fixture, c, el } = await setup();
    dialogResult = { password: '12345678', mustChangePassword: true };
    c['resetPassword'](LIST[1]);
    const post = http.expectOne('/api/users/2/password');
    expect(post.request.body).toEqual({ password: '12345678', mustChangePassword: true });
    post.flush(null, { status: 204, statusText: 'No Content' });
    http.expectOne('/api/users').flush(LIST);
    await fixture.whenStable();
    expect(el.textContent).toContain('Senha de ana redefinida.');
  });

  it('cancelar o diálogo não chama a API', async () => {
    const { c } = await setup();
    dialogResult = undefined;
    c['resetPassword'](LIST[1]);
    http.expectNone('/api/users/2/password');
  });

  it('cria usuário com o checkbox marcado envia true', async () => {
    const { fixture, c } = await setup();
    c['newFullName'].set(' João Silva ');
    c['newUsername'].set('joao');
    c['newPassword'].set('12345678');
    c['newMustChange'].set(true);
    c['create']();
    const req = http.expectOne('/api/users');
    expect(req.request.body.mustChangePassword).toBe(true);
    req.flush({ id: 3, username: 'joao', fullName: 'Nome joao', profiles: [], admin: false, active: true, initialAdmin: false, mustChangePassword: true });
    http.expectOne('/api/users').flush(LIST);
    await fixture.whenStable();
    expect(c['newMustChange']()).toBe(false);
  });

  it('mostra "Troca pendente" para usuário marcado', async () => {
    const marked: AppUserRow[] = [LIST[0], { ...LIST[1], mustChangePassword: true }];
    const { fixture, el } = await setup(marked);
    fixture.detectChanges();
    await fixture.whenStable();
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows[0].textContent).not.toContain('Troca pendente');
    expect(rows[1].textContent).toContain('Troca pendente');
  });

  it('não permite desativar a si mesmo (mensagem do backend)', async () => {
    const { fixture, c, el } = await setup();
    c['toggleActive'](LIST[0]);
    http
      .expectOne('/api/users/1')
      .flush({ error: 'CANNOT_CHANGE_SELF' }, { status: 400, statusText: 'Bad Request' });
    http.expectOne('/api/users').flush(LIST); // recarrega para desfazer a mudança visual
    await fixture.whenStable();
    expect(el.textContent).toContain('Você não pode desativar, excluir nem rebaixar a si mesmo');
  });

  it('usuário inicial tem Administrador e desativar travados', async () => {
    const inicial: AppUserRow[] = [
      { id: 1, username: 'root', fullName: 'Nome root', profiles: [{ id: 1, name: 'Administrador' }], admin: true, active: true, initialAdmin: true, mustChangePassword: false },
      { id: 2, username: 'ana', fullName: 'Nome ana', profiles: [], admin: false, active: true, initialAdmin: false, mustChangePassword: false },
    ];
    const { fixture, c, el } = await setup(inicial);
    fixture.detectChanges();
    await fixture.whenStable();
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows[0].textContent).toContain('Inicial');
    expect(rows[1].textContent).not.toContain('Inicial');
    expect(rows[0].textContent).not.toContain('Desativar');
    const desativar = async (row: Element) => {
      (row.querySelector('button.more') as HTMLButtonElement).click();
      await fixture.whenStable();
      const item = Array.from(document.querySelectorAll('.mat-mdc-menu-panel [mat-menu-item]')).find(
        (b) => b.textContent?.trim() === 'Desativar',
      ) as HTMLButtonElement;
      const disabled = item.disabled;
      (document.querySelector('.cdk-overlay-backdrop') as HTMLElement).click();
      await fixture.whenStable();
      return disabled;
    };
    expect(await desativar(rows[0])).toBe(true);
    expect(await desativar(rows[1])).toBe(false);
    expect(c['systemLocked'](inicial[0], PROFILES[0])).toBe(true);
    expect(c['systemLocked'](inicial[1], PROFILES[0])).toBe(false);
  });

  it('mostra erro INITIAL_ADMIN', async () => {
    const { fixture, c, el } = await setup();
    c['toggleActive'](LIST[0]);
    http.expectOne('/api/users/1').flush({ error: 'INITIAL_ADMIN' }, { status: 409, statusText: 'Conflict' });
    http.expectOne('/api/users').flush(LIST);
    await fixture.whenStable();
    expect(el.textContent).toContain('O administrador inicial não pode perder o perfil Administrador, ser desativado nem excluído.');
  });

  it('perfil desativado não é oferecido a quem não o tem', async () => {
    const withInactive: Profile[] = [...PROFILES, { id: 3, name: 'Legado', description: null, system: false, userCount: 1, active: false }];
    const users: AppUserRow[] = [
      { ...LIST[0] },
      { ...LIST[1], profiles: [{ id: 3, name: 'Legado' }] },
    ];
    const { fixture, c, el } = await setup(users, withInactive);
    expect(c['activeProfiles']().map((p: Profile) => p.name)).toEqual(['Administrador', 'Dev']);

    const options = async (select: Element) => {
      (select.querySelector('.mat-mdc-select-trigger') as HTMLElement).click();
      await fixture.whenStable();
      const panels = document.querySelectorAll('.mat-mdc-select-panel');
      const names = Array.from(panels[panels.length - 1].querySelectorAll('mat-option')).map((o) => o.textContent?.trim());
      (document.querySelector('.cdk-overlay-backdrop') as HTMLElement).click();
      await fixture.whenStable();
      return names;
    };
    expect(await options(el.querySelector('section.new mat-select')!)).toEqual(['Administrador', 'Dev']);
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(await options(rows[0].querySelector('mat-select')!)).toEqual(['Administrador', 'Dev']);
    expect(await options(rows[1].querySelector('mat-select')!)).toEqual(['Administrador', 'Dev', 'Legado (inativo)']);
  });

  it('mostra erro INACTIVE_PROFILE', async () => {
    const { fixture, c, el } = await setup();
    c['rowSelect'](LIST[1], [2]);
    c['rowClosed'](LIST[1], false);
    http.expectOne('/api/users/2').flush({ error: 'INACTIVE_PROFILE' }, { status: 400, statusText: 'Bad Request' });
    http.expectOne('/api/users').flush(LIST);
    await fixture.whenStable();
    expect(el.textContent).toContain('Perfil desativado não pode receber novos usuários.');
  });

  it('excluir pede confirmação e chama DELETE', async () => {
    const { fixture, c } = await setup();
    confirmAnswer = false;
    c['remove'](LIST[1]);
    expect(confirmMsg[0]).toContain('Excluir o usuário ana?');
    http.expectNone('/api/users/2');

    confirmAnswer = true;
    c['remove'](LIST[1]);
    const req = http.expectOne('/api/users/2');
    expect(req.request.method).toBe('DELETE');
    req.flush(null, { status: 204, statusText: 'No Content' });
    http.expectOne('/api/users').flush([LIST[0]]);
    await fixture.whenStable();
    expect(c['users']().length).toBe(1);
    expect(c['message']()?.text).toBe('Usuário ana excluído.');
  });
});
