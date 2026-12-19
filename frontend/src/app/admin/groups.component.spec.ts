import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { CONFIRM } from '../core/dialogs';
import { AccessGroup, AppUserRow, Profile, ServerSummary } from '../core/models';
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

const RESTRICTED: AccessGroup = {
  ...GROUPS[0],
  id: 8,
  name: 'Restrito',
  servers: [{ id: 1, name: 'srv-app01' }, { id: 3, name: 'docker01' }],
  serverFiles: { 3: ['web', 'velho'] },
};

const FILES = [
  { name: 'web', size: 0, lastModified: 0 },
  { name: 'db', size: 0, lastModified: 0 },
];

const USERS: AppUserRow[] = [
  { id: 1, username: 'admin', profiles: [{ id: 1, name: 'Administrador' }], admin: true, active: true, initialAdmin: false, mustChangePassword: false },
  { id: 2, username: 'ana', profiles: [], admin: false, active: true, initialAdmin: false, mustChangePassword: false },
];

const PROFILES: Profile[] = [
  { id: 1, name: 'Administrador', description: null, system: true, userCount: 1 },
  { id: 3, name: 'Dev', description: null, system: false, userCount: 0 },
  { id: 5, name: 'Ops', description: null, system: false, userCount: 0 },
];

describe('GroupsComponent', () => {
  let http: HttpTestingController;
  let confirmAnswer: boolean;
  const confirmSpy = vi.fn((_: string) => confirmAnswer);

  async function setup() {
    confirmAnswer = true;
    confirmSpy.mockClear();
    TestBed.configureTestingModule({
      imports: [GroupsComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: CONFIRM, useValue: confirmSpy },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(GroupsComponent);
    fixture.detectChanges();
    http.expectOne('/api/groups').flush(GROUPS);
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
    expect(cells).toEqual(['Infra', 'Ver · Buscar', '2', '3', '1', 'Ativo', 'DesativarEditarExcluir']);
  });

  it('cria grupo com perfis', async () => {
    const { fixture, c } = await setup();
    c['startNew']();
    c['name'].set('Dev');
    c['profileIds'].set([3]);
    c['save']();
    const req = http.expectOne('/api/groups');
    expect(req.request.body).toEqual({ name: 'Dev', actions: [], serverIds: [], userIds: [], profileIds: [3], serverFiles: {} });
    req.flush(GROUPS[0], { status: 201, statusText: 'Created' });
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('lista de perfis não oferece Administrador', async () => {
    const { c } = await setup();
    expect(c['selectableProfiles']().map((p: Profile) => p.name)).toEqual(['Dev', 'Ops']);
  });

  it('cria grupo enviando ações, servidores e usuários', async () => {
    const { fixture, c } = await setup();
    c['startNew']();
    c['name'].set('Infra');
    c['toggleAction']('SEARCH', true);
    c['serverIds'].set([1]);
    c['userIds'].set([2]);
    expect(c['canSave']()).toBe(true);
    c['save']();
    const req = http.expectOne('/api/groups');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ name: 'Infra', actions: ['SEARCH'], serverIds: [1], userIds: [2], profileIds: [], serverFiles: {} });
    req.flush(GROUPS[0], { status: 201, statusText: 'Created' });
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
    expect(c['editing']()).toBe(false);
  });

  it('mostra erro de nome repetido', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['name'].set('Infra');
    c['save']();
    http.expectOne('/api/groups').flush({ error: 'GROUP_NAME_TAKEN' }, { status: 409, statusText: 'Conflict' });
    await fixture.whenStable();
    expect(el.textContent).toContain('Já existe um grupo com esse nome.');
  });

  it('mostra sempre a dica de administradores', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    await fixture.whenStable();
    expect(el.textContent).toContain('Administradores já veem todos os servidores.');
  });

  it('editar preenche o formulário e envia PUT', async () => {
    const { fixture, c } = await setup();
    c['startEdit'](GROUPS[0]);
    expect(c['name']()).toBe('Infra');
    expect(c['actions']()).toEqual(['SEARCH']);
    expect(c['serverIds']()).toEqual([1, 2]);
    expect(c['userIds']()).toEqual([2, 3, 4]);
    c['save']();
    const req = http.expectOne('/api/groups/7');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body.description).toBe('Time de infraestrutura');
    expect(req.request.body.profileIds).toEqual([5]);
    expect(req.request.body.serverFiles).toEqual({});
    req.flush(GROUPS[0]);
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('servidor Docker selecionado oferece Todos/Escolher; Tomcat não', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['serverIds'].set([1]);
    await fixture.whenStable();
    expect(el.textContent).not.toContain('Todos os containers');
    c['serverIds'].set([1, 3]);
    await fixture.whenStable();
    expect(el.textContent).toContain('docker01');
    expect(el.textContent).toContain('Todos os containers');
  });

  it('escolher chama listFiles e salvar envia os escolhidos', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['name'].set('G');
    c['serverIds'].set([3]);
    c['setMode'](3, 'CHOOSE');
    http.expectOne('/api/servers/3/files').flush(FILES);
    await fixture.whenStable();
    expect(el.textContent).toContain('web');
    expect(el.textContent).toContain('db');
    c['toggleFile'](3, 'web', true);
    c['save']();
    const req = http.expectOne('/api/groups');
    expect(req.request.body.serverFiles).toEqual({ 3: ['web'] });
    req.flush(GROUPS[0], { status: 201, statusText: 'Created' });
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('Todos não envia a chave; Escolher sem nenhum container não deixa salvar', async () => {
    const { fixture, c } = await setup();
    c['startNew']();
    c['name'].set('G');
    c['serverIds'].set([3]);
    c['setMode'](3, 'CHOOSE');
    http.expectOne('/api/servers/3/files').flush(FILES);
    await fixture.whenStable();
    expect(c['canSave']()).toBe(false);
    c['setMode'](3, 'ALL');
    expect(c['canSave']()).toBe(true);
    c['save']();
    const req = http.expectOne('/api/groups');
    expect(req.request.body.serverFiles).toEqual({});
    req.flush(GROUPS[0], { status: 201, statusText: 'Created' });
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('editar grupo restrito carrega o modo Escolher e remarca nomes', async () => {
    const { fixture, c, el } = await setup();
    c['startEdit'](RESTRICTED);
    http.expectOne('/api/servers/3/files').flush(FILES);
    await fixture.whenStable();
    expect(c['serverFiles']()).toEqual({ 3: ['web', 'velho'] });
    const boxes = Array.from(el.querySelectorAll('mat-checkbox')).map((b) => b.textContent?.trim() ?? '');
    expect(boxes.some((t) => t.startsWith('web'))).toBe(true);
    expect(boxes.find((t) => t.startsWith('velho'))).toContain('não encontrado no agente');
  });

  it('salvar sem mexer nos containers reenvia o mesmo serverFiles', async () => {
    const { fixture, c } = await setup();
    c['startEdit'](RESTRICTED);
    http.expectOne('/api/servers/3/files').flush(FILES);
    c['save']();
    const req = http.expectOne('/api/groups/8');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body.serverFiles).toEqual({ 3: ['web', 'velho'] });
    req.flush(RESTRICTED);
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('salvar reenvia serverFiles mesmo se a listagem do agente falhou', async () => {
    const { fixture, c } = await setup();
    c['startEdit'](RESTRICTED);
    http.expectOne('/api/servers/3/files').flush({}, { status: 502, statusText: 'Bad Gateway' });
    c['save']();
    const req = http.expectOne('/api/groups/8');
    expect(req.request.body.serverFiles).toEqual({ 3: ['web', 'velho'] });
    req.flush(RESTRICTED);
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('tirar o servidor do grupo descarta a restrição; Tomcat nunca tem entrada', async () => {
    const { fixture, c } = await setup();
    c['startEdit'](RESTRICTED);
    http.expectOne('/api/servers/3/files').flush(FILES);
    c['serverFiles'].update((m: Record<number, string[] | null>) => ({ ...m, 1: ['x'] }));
    c['serverIds'].set([1]);
    c['save']();
    const req = http.expectOne('/api/groups/8');
    expect(req.request.body.serverFiles).toEqual({});
    req.flush(RESTRICTED);
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('listFiles com erro avisa, mantém gravados e permite digitar nome', async () => {
    const { fixture, c, el } = await setup();
    c['startEdit'](RESTRICTED);
    http.expectOne('/api/servers/3/files').flush({}, { status: 502, statusText: 'Bad Gateway' });
    await fixture.whenStable();
    expect(el.textContent).toContain('Agente fora do ar');
    expect(c['serverFiles']()[3]).toEqual(['web', 'velho']);
    expect(el.querySelector('input[aria-label="Nome do container de docker01"]')).not.toBeNull();
    c['addFile'](3, ' novo ');
    expect(c['serverFiles']()[3]).toEqual(['web', 'velho', 'novo']);
    c['toggleFile'](3, 'velho', false);
    expect(c['serverFiles']()[3]).toEqual(['web', 'novo']);
  });

  it('addFile rejeita nome com mais de 100 caracteres e avisa', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['serverIds'].set([3]);
    c['setMode'](3, 'CHOOSE');
    http.expectOne('/api/servers/3/files').flush(FILES);
    c['addFile'](3, 'x'.repeat(101));
    await fixture.whenStable();
    expect(c['serverFiles']()[3]).toEqual([]);
    expect(el.textContent).toContain('no máximo 100 caracteres');
    c['addFile'](3, 'x'.repeat(100));
    expect(c['serverFiles']()[3]).toEqual(['x'.repeat(100)]);
    expect(c['message']()).toBeNull();
  });

  it('mostra erro INVALID_SERVER_FILES', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['name'].set('G');
    c['save']();
    http.expectOne('/api/groups').flush({ error: 'INVALID_SERVER_FILES' }, { status: 400, statusText: 'Bad Request' });
    await fixture.whenStable();
    expect(el.textContent).toContain('o servidor precisa estar no grupo e ser Docker');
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
    expect(row.textContent).toContain('Ativar');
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
});
