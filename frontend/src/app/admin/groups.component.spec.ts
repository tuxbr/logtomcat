import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { CONFIRM } from '../core/dialogs';
import { AccessGroup, AppUserRow, Profile, ServerSummary } from '../core/models';
import { GroupsComponent, maskMatches } from './groups.component';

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
  { id: 4, name: 'docker02', baseUrl: 'http://e', type: 'DOCKER', status: 'ONLINE', actions: ['VIEW', 'SEARCH', 'STREAM', 'DOWNLOAD'] },
];

const RESTRICTED: AccessGroup = {
  ...GROUPS[0],
  id: 8,
  name: 'Restrito',
  servers: [{ id: 1, name: 'srv-app01' }, { id: 3, name: 'docker01' }],
  hiddenFiles: { 3: ['web', 'velho'] },
};

const FILES = [
  { name: 'web', size: 0, lastModified: 0 },
  { name: 'db', size: 0, lastModified: 0 },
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
    expect(cells).toEqual(['Infra', 'Ver · Buscar', '2', '3', '1', 'Ativo', '']);
  });

  it('cria grupo com perfis', async () => {
    const { fixture, c } = await setup();
    c['startNew']();
    c['name'].set('Dev');
    c['profileIds'].set([3]);
    c['save']();
    const req = http.expectOne('/api/groups');
    expect(req.request.body).toEqual({ name: 'Dev', actions: [], serverIds: [], userIds: [], profileIds: [3], hiddenFiles: {} });
    req.flush(GROUPS[0], { status: 201, statusText: 'Created' });
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('lista de perfis não oferece Administrador', async () => {
    const { c } = await setup();
    expect(c['selectableProfiles']().map((p: Profile) => p.name)).toEqual(['Dev', 'Ops']);
  });

  it('opções de usuário mostram o nome', async () => {
    const { fixture, c } = await setup();
    c['startNew']();
    await fixture.whenStable();
    const selects = fixture.nativeElement.querySelectorAll('mat-select');
    (selects[selects.length - 2] as HTMLElement).click();
    await fixture.whenStable();
    const opts = Array.from(document.querySelectorAll('mat-option')).map((o) => o.textContent?.trim());
    expect(opts).toEqual(['Nome admin', 'Nome ana']);
  });

  it('opções de perfil mostram a descrição, ou o nome quando não há', async () => {
    const { fixture, c } = await setup();
    c['startNew']();
    await fixture.whenStable();
    const selects = fixture.nativeElement.querySelectorAll('mat-select');
    (selects[selects.length - 1] as HTMLElement).click();
    await fixture.whenStable();
    const opts = Array.from(document.querySelectorAll('mat-option')).map((o) => o.textContent?.trim());
    expect(opts).toEqual(['Desenvolvedores', 'Ops']);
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
    expect(req.request.body).toEqual({ name: 'Infra', actions: ['SEARCH'], serverIds: [1], userIds: [2], profileIds: [], hiddenFiles: {} });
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
    expect(req.request.body.hiddenFiles).toEqual({});
    req.flush(GROUPS[0]);
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('selecionar servidor Docker lista os containers; Tomcat não', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['setServers']([1]);
    http.expectNone('/api/servers/1/files');
    await fixture.whenStable();
    expect(el.querySelector('.docker')).toBeNull();
    c['setServers']([1, 3]);
    http.expectOne('/api/servers/3/files').flush(FILES);
    await fixture.whenStable();
    const docker = el.querySelector('.docker')!;
    expect(docker.textContent).toContain('docker01');
    expect(docker.textContent).toContain('Vê todos os containers');
    const nomes = Array.from(docker.querySelectorAll('.nome')).map((n) => n.textContent?.trim());
    expect(nomes).toEqual(['db', 'web']);
    c['setServers']([3]);
    http.expectNone('/api/servers/3/files');
  });

  it('vários Docker viram um painel cada; os recém-selecionados abrem', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['setServers']([3]);
    http.expectOne('/api/servers/3/files').flush(FILES);
    c['setOpen'](3, false);
    c['setServers']([3, 4]);
    http.expectOne('/api/servers/4/files').flush([{ name: 'cache', size: 0, lastModified: 0 }]);
    await fixture.whenStable();
    const paineis = Array.from(el.querySelectorAll('mat-expansion-panel.docker'));
    expect(paineis.map((p) => p.querySelector('mat-panel-title')?.textContent?.trim())).toEqual(['docker01', 'docker02']);
    expect(paineis.map((p) => p.classList.contains('mat-expanded'))).toEqual([false, true]);
    expect(paineis[1].querySelector('mat-panel-description')?.textContent).toContain('Vê todos os containers');
  });

  it('editar grupo com vários Docker começa com os painéis fechados; com um só, aberto', async () => {
    const { fixture, c } = await setup();
    c['startEdit']({ ...RESTRICTED, servers: [{ id: 3, name: 'docker01' }, { id: 4, name: 'docker02' }] });
    http.expectOne('/api/servers/3/files').flush(FILES);
    http.expectOne('/api/servers/4/files').flush([]);
    expect(c['isOpen'](3)).toBe(false);
    expect(c['isOpen'](4)).toBe(false);
    c['cancel']();
    c['startEdit'](RESTRICTED);
    http.expectOne('/api/servers/3/files').flush(FILES);
    await fixture.whenStable();
    expect(c['isOpen'](3)).toBe(true);
  });

  it('marcar container o oculta e salvar envia os ocultos', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['name'].set('G');
    c['setServers']([3]);
    http.expectOne('/api/servers/3/files').flush(FILES);
    c['toggleFile'](3, 'web', true);
    await fixture.whenStable();
    expect(el.querySelector('.docker')!.textContent).toContain('1 container oculto');
    expect(el.querySelector('li.oculto')!.textContent).toContain('web');
    c['save']();
    const req = http.expectOne('/api/groups');
    expect(req.request.body.hiddenFiles).toEqual({ 3: ['web'] });
    req.flush(GROUPS[0], { status: 201, statusText: 'Created' });
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('sem ocultos não envia a chave; Mostrar todos limpa os ocultos', async () => {
    const { fixture, c } = await setup();
    c['startEdit'](RESTRICTED);
    http.expectOne('/api/servers/3/files').flush(FILES);
    expect(c['canSave']()).toBe(true);
    c['showAll'](3);
    c['save']();
    const req = http.expectOne('/api/groups/8');
    expect(req.request.body.hiddenFiles).toEqual({});
    req.flush(RESTRICTED);
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('editar grupo com ocultos marca os nomes e avisa os não encontrados', async () => {
    const { fixture, c, el } = await setup();
    c['startEdit'](RESTRICTED);
    http.expectOne('/api/servers/3/files').flush(FILES);
    await fixture.whenStable();
    expect(c['hiddenFiles']()).toEqual({ 3: ['web', 'velho'] });
    expect(el.textContent).toContain('2 containers ocultos');
    const ocultos = Array.from(el.querySelectorAll('li.oculto')).map((b) => b.textContent?.trim() ?? '');
    expect(ocultos.some((t) => t.startsWith('web'))).toBe(true);
    expect(ocultos.find((t) => t.startsWith('velho'))).toContain('não encontrado no agente');
    const livre = Array.from(el.querySelectorAll('.lista li:not(.oculto)')).map((b) => b.textContent?.trim());
    expect(livre).toEqual(['db']);
  });

  it('filtro mostra só os containers com o texto', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['setServers']([3]);
    const muitos = ['api', 'web', 'db', 'cache', 'fila', 'proxy', 'web-admin', 'worker'];
    http.expectOne('/api/servers/3/files').flush(muitos.map((name) => ({ name, size: 0, lastModified: 0 })));
    await fixture.whenStable();
    expect(el.textContent).toContain('Filtrar containers');
    c['setFilter'](3, 'WEB');
    await fixture.whenStable();
    const nomes = Array.from(el.querySelectorAll('.nome')).map((n) => n.textContent?.trim());
    expect(nomes).toEqual(['web', 'web-admin']);
    c['setFilter'](3, 'nada');
    await fixture.whenStable();
    expect(el.textContent).toContain('Nenhum container com esse nome.');
  });

  it('salvar sem mexer nos containers reenvia o mesmo hiddenFiles', async () => {
    const { fixture, c } = await setup();
    c['startEdit'](RESTRICTED);
    http.expectOne('/api/servers/3/files').flush(FILES);
    c['save']();
    const req = http.expectOne('/api/groups/8');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body.hiddenFiles).toEqual({ 3: ['web', 'velho'] });
    req.flush(RESTRICTED);
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('salvar reenvia hiddenFiles mesmo se a listagem do agente falhou', async () => {
    const { fixture, c } = await setup();
    c['startEdit'](RESTRICTED);
    http.expectOne('/api/servers/3/files').flush({}, { status: 502, statusText: 'Bad Gateway' });
    c['save']();
    const req = http.expectOne('/api/groups/8');
    expect(req.request.body.hiddenFiles).toEqual({ 3: ['web', 'velho'] });
    req.flush(RESTRICTED);
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('tirar o servidor do grupo descarta os ocultos; Tomcat nunca tem entrada', async () => {
    const { fixture, c } = await setup();
    c['startEdit'](RESTRICTED);
    http.expectOne('/api/servers/3/files').flush(FILES);
    c['hiddenFiles'].update((m: Record<number, string[]>) => ({ ...m, 1: ['x'] }));
    c['setServers']([1]);
    c['save']();
    const req = http.expectOne('/api/groups/8');
    expect(req.request.body.hiddenFiles).toEqual({});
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
    expect(c['hiddenFiles']()[3]).toEqual(['web', 'velho']);
    expect(el.querySelector('input[aria-label="Nome do container de docker01"]')).not.toBeNull();
    c['addFile'](3, ' novo ');
    expect(c['hiddenFiles']()[3]).toEqual(['web', 'velho', 'novo']);
    c['toggleFile'](3, 'velho', false);
    expect(c['hiddenFiles']()[3]).toEqual(['web', 'novo']);
  });

  it('máscara oculta os containers que casam e é enviada como digitada', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['name'].set('G');
    c['setServers']([3]);
    http.expectOne('/api/servers/3/files').flush([...FILES, { name: 'web_api.1.x9', size: 0, lastModified: 0 }]);
    c['addFile'](3, 'web*');
    await fixture.whenStable();
    const itens = Array.from(el.querySelectorAll('.lista li')).map((li) => li.textContent?.trim() ?? '');
    expect(itens[0]).toContain('web*');
    expect(itens[0]).toContain('máscara · 2 containers');
    expect(itens.find((t) => t.startsWith('web_api'))).toContain('oculto por web*');
    expect(el.querySelectorAll('.lista li.oculto').length).toBe(3);
    expect(el.querySelector('.docker')!.textContent).toContain('2 containers ocultos · 1 máscara');
    c['save']();
    const req = http.expectOne('/api/groups');
    expect(req.request.body.hiddenFiles).toEqual({ 3: ['web*'] });
    req.flush(GROUPS[0], { status: 201, statusText: 'Created' });
    http.expectOne('/api/groups').flush(GROUPS);
    await fixture.whenStable();
  });

  it('maskMatches usa * e ? como o backend', () => {
    expect(maskMatches('pgadmin*', 'pgadmin_pgadmin.1.a53hw1n')).toBe(true);
    expect(maskMatches('pgadmin*', 'portainer_agent')).toBe(false);
    expect(maskMatches('web.?', 'web.1')).toBe(true);
    expect(maskMatches('web.?', 'web.12')).toBe(false);
    expect(maskMatches('a.b*', 'axb')).toBe(false);
  });

  it('addFile rejeita nome com mais de 100 caracteres e avisa', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['setServers']([3]);
    http.expectOne('/api/servers/3/files').flush(FILES);
    c['addFile'](3, 'x'.repeat(101));
    await fixture.whenStable();
    expect(c['hiddenFiles']()[3]).toBeUndefined();
    expect(el.textContent).toContain('no máximo 100 caracteres');
    c['addFile'](3, 'x'.repeat(100));
    expect(c['hiddenFiles']()[3]).toEqual(['x'.repeat(100)]);
    expect(c['message']()).toBeNull();
  });

  it('mostra erro INVALID_SERVER_FILES', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['name'].set('G');
    c['save']();
    http.expectOne('/api/groups').flush({ error: 'INVALID_SERVER_FILES' }, { status: 400, statusText: 'Bad Request' });
    await fixture.whenStable();
    expect(el.textContent).toContain('Containers ocultos inválidos');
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
});
