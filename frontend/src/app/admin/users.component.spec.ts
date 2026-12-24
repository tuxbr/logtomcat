import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { MatDialog } from '@angular/material/dialog';
import { CONFIRM } from '../core/dialogs';
import { of } from 'rxjs';
import { AppUserRow, Profile } from '../core/models';
import { CreateUserDialogComponent } from './create-user-dialog.component';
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
  let dialogResult: unknown;
  let dialogOpen: ReturnType<typeof vi.fn>;

  async function setup(users: AppUserRow[] = LIST, profiles: Profile[] = PROFILES) {
    dialogResult = undefined;
    confirmMsg = [];
    confirmAnswer = true;
    dialogOpen = vi.fn(() => ({ afterClosed: () => of(dialogResult) }));
    TestBed.configureTestingModule({
      imports: [UsersComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: CONFIRM, useValue: (m: string) => (confirmMsg.push(m), confirmAnswer) },
        { provide: MatDialog, useValue: { open: dialogOpen } },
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

  it('mostra botão Novo usuário no cabeçalho e não exibe formulário inline', async () => {
    const { el } = await setup();
    const button = el.querySelector('header.page-head button') as HTMLButtonElement | null;
    expect(button?.textContent?.trim()).toBe('Novo usuário');
    expect(el.querySelector('section.new')).toBeNull();
  });

  it('mostra Login antes de Nome na tabela', async () => {
    const { el } = await setup();
    const heads = Array.from(el.querySelectorAll('th')).map((h) => h.textContent?.trim());
    expect(heads.slice(0, 2)).toEqual(['Login', 'Nome']);
  });

  it('abre o modal de criação com apenas os perfis ativos e recarrega ao criar', async () => {
    const withInactive: Profile[] = [...PROFILES, { id: 3, name: 'Legado', description: null, system: false, userCount: 1, active: false }];
    const created: AppUserRow = {
      id: 3,
      username: 'joao',
      fullName: 'João Silva',
      profiles: [{ id: 2, name: 'Dev' }],
      admin: false,
      active: true,
      initialAdmin: false,
      mustChangePassword: false,
    };
    const { fixture, el } = await setup(LIST, withInactive);
    dialogResult = created;

    (el.querySelector('header.page-head button') as HTMLButtonElement).click();
    expect(dialogOpen).toHaveBeenCalledWith(CreateUserDialogComponent, {
      data: { profiles: PROFILES },
    });

    http.expectOne('/api/users').flush([...LIST, created]);
    await fixture.whenStable();
    expect(el.textContent).toContain('Usuário joao criado.');
    expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(3);
  });

  it('cancelar o modal de criação não recarrega nem mostra mensagem', async () => {
    const { fixture, el } = await setup();
    dialogResult = undefined;

    (el.querySelector('header.page-head button') as HTMLButtonElement).click();
    await fixture.whenStable();
    http.expectNone('/api/users');
    expect(el.querySelector('.msg')).toBeNull();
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

  describe('filtros', () => {
    const MIXED: AppUserRow[] = [
      { id: 1, username: 'admin', fullName: 'Administrador', profiles: [{ id: 1, name: 'Administrador' }], admin: true, active: true, initialAdmin: true, mustChangePassword: false },
      { id: 2, username: 'jcosta', fullName: 'João Costa', profiles: [], admin: false, active: true, initialAdmin: false, mustChangePassword: false },
      { id: 3, username: 'maria', fullName: 'Maria Souza', profiles: [], admin: false, active: false, initialAdmin: false, mustChangePassword: false },
    ];

    it('filtra por login e por nome ignorando maiúsculas e acentos', async () => {
      const { fixture, el } = await setup(MIXED);
      const input = el.querySelector('.filters input[type=search]') as HTMLInputElement;
      const type = async (value: string) => {
        input.value = value;
        input.dispatchEvent(new Event('input'));
        await fixture.whenStable();
      };

      await type('jcosta');
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(1);
      expect(el.querySelector('tr.mat-mdc-row')?.textContent).toContain('jcosta');

      await type('joao');
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(1);
      expect(el.querySelector('tr.mat-mdc-row')?.textContent).toContain('jcosta');

      await type('SOUZA');
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(1);
      expect(el.querySelector('tr.mat-mdc-row')?.textContent).toContain('maria');
    });

    it('filtra por situação (Ativo / Inativo / Todas)', async () => {
      const { fixture, c, el } = await setup(MIXED);
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(3);

      c['statusFilter'].set('ACTIVE');
      await fixture.whenStable();
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(2);
      expect(el.textContent).not.toContain('maria');

      c['statusFilter'].set('INACTIVE');
      await fixture.whenStable();
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(1);
      expect(el.querySelector('tr.mat-mdc-row')?.textContent).toContain('maria');

      c['statusFilter'].set('ALL');
      await fixture.whenStable();
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(3);
    });

    it('combina texto e situação, mostra vazio e limpa os filtros', async () => {
      const { fixture, c, el } = await setup(MIXED);
      expect(el.querySelector('.filters button')).toBeNull();

      c['search'].set('maria');
      c['statusFilter'].set('ACTIVE');
      await fixture.whenStable();
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(0);
      expect(el.querySelector('.empty')?.textContent?.trim()).toBe('Nenhum usuário encontrado.');

      const clearBtn = el.querySelector('.filters button') as HTMLButtonElement;
      expect(clearBtn.textContent?.trim()).toBe('Limpar');
      clearBtn.click();
      await fixture.whenStable();
      expect(c['search']()).toBe('');
      expect(c['statusFilter']()).toBe('ALL');
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(3);
      expect(el.querySelector('.empty')).toBeNull();
      expect(el.querySelector('.filters button')).toBeNull();
    });
  });
});
