import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { MatDialog } from '@angular/material/dialog';
import { of } from 'rxjs';
import { CONFIRM } from '../core/dialogs';
import { AccessGroup, AppUserRow, Profile, ServerSummary } from '../core/models';
import { GroupDialogComponent } from './group-dialog.component';
import { GroupsComponent } from './groups.component';

type C = GroupsComponent & Record<string, any>;

const GROUPS: AccessGroup[] = [
  {
    id: 7,
    name: 'Infra',
    description: 'Time de infraestrutura',
    actions: ['SEARCH'],
    servers: [
      { id: 1, name: 'srv-app01' },
      { id: 2, name: 'srv-app02' },
    ],
    users: [
      { id: 2, name: 'ana' },
      { id: 3, name: 'bia' },
      { id: 4, name: 'caio' },
    ],
    profiles: [{ id: 5, name: 'Dev' }],
    active: true,
  },
];

const SERVERS: ServerSummary[] = [
  { id: 1, name: 'srv-app01', baseUrl: 'http://a', type: 'TOMCAT', status: 'ONLINE', actions: ['VIEW', 'SEARCH', 'STREAM', 'DOWNLOAD'] },
  { id: 2, name: 'srv-app02', baseUrl: 'http://b', type: 'TOMCAT', status: 'ONLINE', actions: ['VIEW', 'SEARCH', 'STREAM', 'DOWNLOAD'] },
  { id: 3, name: 'docker01', baseUrl: 'http://d', type: 'DOCKER', status: 'ONLINE', actions: ['VIEW', 'SEARCH', 'STREAM', 'DOWNLOAD'] },
];

const USERS: AppUserRow[] = [
  { id: 1, username: 'admin', fullName: 'Nome admin', profiles: [{ id: 1, name: 'Administrador' }], admin: true, active: true, initialAdmin: false, mustChangePassword: false },
  { id: 2, username: 'ana', fullName: 'Nome ana', profiles: [], admin: false, active: true, initialAdmin: false, mustChangePassword: false },
];

const PROFILES: Profile[] = [
  { id: 1, name: 'Administrador', description: null, system: true, userCount: 1, active: true },
  { id: 3, name: 'Dev', description: 'Desenvolvedores', system: false, userCount: 0, active: true },
  { id: 5, name: 'Ops', description: null, system: false, userCount: 0, active: true },
];

describe('GroupsComponent', () => {
  let http: HttpTestingController;
  let confirmAnswer: boolean;
  const confirmSpy = vi.fn((_: string) => confirmAnswer);
  let dialogResult: AccessGroup | undefined;
  let dialogOpen: ReturnType<typeof vi.fn>;

  async function setup(groups: AccessGroup[] = GROUPS) {
    confirmAnswer = true;
    confirmSpy.mockClear();
    dialogResult = undefined;
    dialogOpen = vi.fn(() => ({ afterClosed: () => of(dialogResult) }));
    TestBed.configureTestingModule({
      imports: [GroupsComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: CONFIRM, useValue: confirmSpy },
        { provide: MatDialog, useValue: { open: dialogOpen } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(GroupsComponent);
    fixture.detectChanges();
    http.expectOne('/api/groups').flush(groups);
    http.expectOne('/api/servers').flush(SERVERS);
    http.expectOne('/api/users').flush(USERS);
    http.expectOne('/api/profiles').flush(PROFILES);
    await fixture.whenStable();
    return { fixture, c: fixture.componentInstance as C, el: fixture.nativeElement as HTMLElement };
  }

  afterEach(() => http.verify());

  it('lista grupos com ações e contagens', async () => {
    const { el } = await setup();
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows.length).toBe(1);
    const text = rows[0].textContent ?? '';
    expect(text).toContain('Infra');
    expect(text).toContain('Ver · Buscar');
    const cells = Array.from(rows[0].querySelectorAll('td')).map((td) => td.textContent?.trim());
    expect(cells).toContain('2');
    expect(cells).toContain('3');
  });

  it('mostra coluna Perfis', async () => {
    const { el } = await setup();
    const headers = Array.from(el.querySelectorAll('th')).map((th) => th.textContent?.trim());
    expect(headers).toContain('Perfis');
    const cells = Array.from(el.querySelectorAll('tr.mat-mdc-row td')).map((td) => td.textContent?.trim());
    expect(cells).toEqual(['Infra', 'Ver · Buscar', '2', '3', '1', 'Ativo', '']);
  });

  it('abre o modal de novo grupo ao clicar no botão e recarrega ao salvar', async () => {
    const { fixture, el } = await setup();
    const created: AccessGroup = { ...GROUPS[0], id: 8, name: 'Dev' };
    dialogResult = created;

    (el.querySelector('header.page-head button') as HTMLButtonElement).click();
    expect(dialogOpen).toHaveBeenCalledWith(GroupDialogComponent, {
      data: { group: null, servers: SERVERS, users: USERS, profiles: PROFILES },
      width: '860px',
      maxWidth: '95vw',
    });

    http.expectOne('/api/groups').flush([...GROUPS, created]);
    await fixture.whenStable();
    expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(2);
  });

  it('cancelar o modal não recarrega os grupos', async () => {
    const { fixture, el } = await setup();
    dialogResult = undefined;

    (el.querySelector('header.page-head button') as HTMLButtonElement).click();
    await fixture.whenStable();
    http.expectNone('/api/groups');
  });

  it('Editar abre o modal com o grupo e recarrega ao salvar', async () => {
    const { fixture, c } = await setup();
    dialogResult = GROUPS[0];

    c['startEdit'](GROUPS[0]);
    expect(dialogOpen).toHaveBeenCalledWith(GroupDialogComponent, {
      data: { group: GROUPS[0], servers: SERVERS, users: USERS, profiles: PROFILES },
      width: '860px',
      maxWidth: '95vw',
    });

    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('desativar pede confirmação e chama PUT active=false', async () => {
    const { fixture, c, el } = await setup();
    confirmAnswer = false;
    c['toggleActive'](GROUPS[0]);
    expect(confirmSpy).toHaveBeenCalledWith(
      'Desativar o grupo Infra? 3 usuário(s) perderão o acesso dado por ele até que seja reativado.',
    );
    http.expectNone('/api/groups/7/active');

    confirmAnswer = true;
    c['toggleActive'](GROUPS[0]);
    const req = http.expectOne('/api/groups/7/active');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({ active: false });
    const inactive = { ...GROUPS[0], active: false };
    req.flush(inactive);
    http.expectOne('/api/groups').flush([inactive]);
    await fixture.whenStable();
    const row = el.querySelector('tr.mat-mdc-row')!;
    expect(row.classList).toContain('inativo');
    expect(row.textContent).toContain('Inativo');
    (row.querySelector('button.more') as HTMLButtonElement).click();
    await fixture.whenStable();
    const items = Array.from(document.querySelectorAll('.mat-mdc-menu-panel [mat-menu-item]')).map((b) =>
      b.textContent?.trim(),
    );
    expect(items).toEqual(['Editar', 'Ativar', 'Excluir']);
  });

  it('ativar não pede confirmação e chama PUT active=true', async () => {
    const { fixture, c } = await setup();
    c['toggleActive']({ ...GROUPS[0], active: false });
    expect(confirmSpy).not.toHaveBeenCalled();
    const req = http.expectOne('/api/groups/7/active');
    expect(req.request.body).toEqual({ active: true });
    req.flush(GROUPS[0]);
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('excluir pede confirmação e chama DELETE', async () => {
    const { fixture, c } = await setup();
    confirmAnswer = false;
    c['remove'](GROUPS[0]);
    expect(confirmSpy).toHaveBeenCalledWith('Excluir o grupo Infra? 3 usuário(s) perderão o acesso dado por ele.');
    http.expectNone('/api/groups/7');

    confirmAnswer = true;
    c['remove'](GROUPS[0]);
    const req = http.expectOne('/api/groups/7');
    expect(req.request.method).toBe('DELETE');
    req.flush(null, { status: 204, statusText: 'No Content' });
    http.expectOne('/api/groups').flush([]);
    await fixture.whenStable();
    expect(c['groups']().length).toBe(0);
  });

  describe('filtros', () => {
    const MIXED: AccessGroup[] = [
      GROUPS[0],
      { ...GROUPS[0], id: 8, name: 'Produção', active: true },
      { ...GROUPS[0], id: 9, name: 'Legado', active: false },
    ];

    it('filtra por nome ignorando maiúsculas e acentos', async () => {
      const { fixture, el } = await setup(MIXED);
      const input = el.querySelector('.filters input[type=search]') as HTMLInputElement;
      const type = async (value: string) => {
        input.value = value;
        input.dispatchEvent(new Event('input'));
        await fixture.whenStable();
      };

      await type('producao');
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(1);
      expect(el.querySelector('tr.mat-mdc-row')?.textContent).toContain('Produção');

      await type('INFRA');
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(1);
      expect(el.querySelector('tr.mat-mdc-row')?.textContent).toContain('Infra');
    });

    it('filtra por situação (Ativo / Inativo / Todas)', async () => {
      const { fixture, c, el } = await setup(MIXED);
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(3);

      c['statusFilter'].set('ACTIVE');
      await fixture.whenStable();
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(2);
      expect(el.textContent).not.toContain('Legado');

      c['statusFilter'].set('INACTIVE');
      await fixture.whenStable();
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(1);
      expect(el.querySelector('tr.mat-mdc-row')?.textContent).toContain('Legado');

      c['statusFilter'].set('ALL');
      await fixture.whenStable();
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(3);
    });

    it('combina nome e situação, mostra vazio e limpa os filtros', async () => {
      const { fixture, c, el } = await setup(MIXED);
      expect(el.querySelector('.filters button')).toBeNull();

      c['search'].set('legado');
      c['statusFilter'].set('ACTIVE');
      await fixture.whenStable();
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(0);
      expect(el.querySelector('.empty')?.textContent?.trim()).toBe('Nenhum grupo encontrado.');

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
