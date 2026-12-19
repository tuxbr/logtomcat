import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { CONFIRM } from '../core/dialogs';
import { ServerAction, ServerSummary } from '../core/models';
import { ServersComponent } from './servers.component';

type C = ServersComponent & Record<string, any>;

const ALL: ServerAction[] = ['VIEW', 'SEARCH', 'STREAM', 'DOWNLOAD'];
const LIST: ServerSummary[] = [
  { id: 1, name: 'srv-app01', baseUrl: 'http://a:8080/logagent', tomcatVersion: '10', status: 'ONLINE', actions: ALL },
  { id: 2, name: 'srv-app02', baseUrl: 'http://b:8080/logagent', tomcatVersion: '9', status: 'OFFLINE', actions: ALL },
];

const GROUPS = [{ id: 1, name: 'Infra' }];
const USERS = [
  { id: 2, username: 'ana', profiles: [], admin: false, active: true },
  { id: 9, username: 'root', profiles: [], admin: true, active: true },
];
const PROFILES = [
  { id: 1, name: 'Administrador', description: null, system: true, userCount: 1 },
  { id: 3, name: 'Dev', description: null, system: false, userCount: 2 },
];

describe('ServersComponent', () => {
  let http: HttpTestingController;
  let confirmAnswer: boolean;
  const confirmSpy = vi.fn((_: string) => confirmAnswer);

  async function setup() {
    confirmAnswer = true;
    confirmSpy.mockClear();
    TestBed.configureTestingModule({
      imports: [ServersComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: CONFIRM, useValue: confirmSpy },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(ServersComponent);
    fixture.detectChanges();
    http.expectOne('/api/servers').flush(LIST);
    http.expectOne('/api/groups').flush(GROUPS);
    http.expectOne('/api/users').flush(USERS);
    http.expectOne('/api/profiles').flush(PROFILES);
    await fixture.whenStable();
    return { fixture, c: fixture.componentInstance as C, el: fixture.nativeElement as HTMLElement };
  }

  afterEach(() => http.verify());

  it('lista servidores com status', async () => {
    const { el } = await setup();
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('srv-app01');
    expect(rows[0].textContent).toContain('Online');
    expect(rows[1].textContent).toContain('Offline');
  });

  it('salvar novo exige nome, URL e token', async () => {
    const { fixture, c } = await setup();
    c['startNew']();
    c['name'].set('srv-novo');
    c['baseUrl'].set('http://c:8080/logagent');
    expect(c['canSave']()).toBe(false);
    c['token'].set('segredo');
    expect(c['canSave']()).toBe(true);

    c['save']();
    const req = http.expectOne('/api/servers');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({
      name: 'srv-novo',
      baseUrl: 'http://c:8080/logagent',
      tomcatVersion: '',
      token: 'segredo',
      groupIds: [],
      grants: [],
    });
    req.flush({ id: 3, name: 'srv-novo', baseUrl: 'http://c:8080/logagent', status: 'ONLINE', actions: ALL });
    http.expectOne('/api/servers').flush(LIST);
    await fixture.whenStable();
    expect(c['editing']()).toBe(false);
  });

  it('editar com token vazio envia token vazio (mantém o atual)', async () => {
    const { fixture, c } = await setup();
    c['startEdit'](LIST[0]);
    expect(c['name']()).toBe('srv-app01');
    expect(c['token']()).toBe('');
    expect(c['canSave']()).toBe(true);
    c['save']();
    const req = http.expectOne('/api/servers/1');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body.token).toBe('');
    req.flush(LIST[0]);
    http.expectOne('/api/servers').flush(LIST);
    await fixture.whenStable();
  });

  it('edição carrega grupos e diretos existentes', async () => {
    const { fixture, c } = await setup();
    c['startEdit']({
      ...LIST[0],
      groups: [{ id: 7, name: 'Infra' }],
      grants: [
        { id: 1, user: { id: 2, name: 'ana' }, profile: null, actions: ['VIEW', 'SEARCH'] },
        { id: 2, user: null, profile: { id: 5, name: 'Dev' }, actions: ['VIEW'] },
      ],
    });
    c['save']();
    const req = http.expectOne('/api/servers/1');
    expect(req.request.body.groupIds).toEqual([7]);
    expect(req.request.body.grants).toEqual([
      { userId: 2, actions: ['SEARCH'] },
      { profileId: 5, actions: [] },
    ]);
    req.flush(LIST[0]);
    http.expectOne('/api/servers').flush(LIST);
    await fixture.whenStable();
  });

  it('salva grupos e acessos diretos', async () => {
    const { fixture, c } = await setup();
    c['startEdit'](LIST[0]);
    c['groupIds'].set([1]);
    c['addRow']();
    c['setSubject'](0, 2);
    c['toggleAction'](0, 'SEARCH', true);
    c['addRow']();
    c['setType'](1, 'PROFILE');
    c['setSubject'](1, 3);
    c['save']();
    const req = http.expectOne('/api/servers/1');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({
      name: 'srv-app01',
      baseUrl: 'http://a:8080/logagent',
      tomcatVersion: '10',
      token: '',
      groupIds: [1],
      grants: [
        { userId: 2, actions: ['SEARCH'] },
        { profileId: 3, actions: [] },
      ],
    });
    req.flush(LIST[0]);
    http.expectOne('/api/servers').flush(LIST);
    await fixture.whenStable();
  });

  it('linha sem sujeito bloqueia salvar; trocar o tipo limpa o sujeito', async () => {
    const { c } = await setup();
    c['startEdit'](LIST[0]);
    c['addRow']();
    expect(c['canSave']()).toBe(false);
    c['setSubject'](0, 2);
    expect(c['canSave']()).toBe(true);
    c['setType'](0, 'PROFILE');
    expect(c['rows']()[0].subjectId).toBeNull();
    expect(c['canSave']()).toBe(false);
    c['removeRow'](0);
    expect(c['canSave']()).toBe(true);
  });

  it('seletor de perfis não oferece o perfil de sistema e mostra Ver (sempre) desabilitado', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['addRow']();
    c['setType'](0, 'PROFILE');
    fixture.detectChanges();
    await fixture.whenStable();
    expect(c['selectableProfiles']().map((p: { name: string }) => p.name)).toEqual(['Dev']);
    expect(el.textContent).toContain('Ver (sempre)');
    expect(el.textContent).toContain('Adicionar acesso direto');
    expect(el.querySelector('mat-checkbox.mat-mdc-checkbox-disabled')).not.toBeNull();
  });

  it('tabela mostra quantidades de grupos e diretos', async () => {
    const { el } = await setup();
    expect(el.querySelectorAll('tr.mat-mdc-header-row th')[4].textContent).toContain('Grupos');
    expect(el.querySelectorAll('tr.mat-mdc-header-row th')[5].textContent).toContain('Diretos');
  });

  it('mostra erro DUPLICATE_GRANT', async () => {
    const { fixture, c, el } = await setup();
    c['startEdit'](LIST[0]);
    c['save']();
    http.expectOne('/api/servers/1').flush({ error: 'DUPLICATE_GRANT' }, { status: 400, statusText: 'Bad Request' });
    await fixture.whenStable();
    expect(el.textContent).toContain('O mesmo usuário ou perfil aparece mais de uma vez nos acessos diretos.');
  });

  it('nome duplicado e URL inválida mostram mensagem', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['name'].set('srv-app01');
    c['baseUrl'].set('http://x');
    c['token'].set('t');
    c['save']();
    http.expectOne('/api/servers').flush({ error: 'NAME_TAKEN' }, { status: 409, statusText: 'Conflict' });
    await fixture.whenStable();
    expect(el.textContent).toContain('Já existe um servidor com esse nome');

    c['save']();
    http.expectOne('/api/servers').flush({ error: 'INVALID_URL' }, { status: 400, statusText: 'Bad Request' });
    await fixture.whenStable();
    expect(el.textContent).toContain('URL inválida');
  });

  it('Testar conexão mostra serverInfo ou a mensagem de erro', async () => {
    const { fixture, c, el } = await setup();
    c['test'](LIST[0]);
    http
      .expectOne('/api/servers/1/test')
      .flush({ ok: true, info: { serverInfo: 'Apache Tomcat/10.1.63', agentVersion: '1.0.0' } });
    c['test'](LIST[1]);
    http.expectOne('/api/servers/2/test').flush({ ok: false, error: 'Token recusado pelo agente' });
    await fixture.whenStable();
    expect(el.textContent).toContain('OK: Apache Tomcat/10.1.63');
    expect(el.textContent).toContain('Falhou: Token recusado pelo agente');
  });

  it('excluir pede confirmação', async () => {
    const { fixture, c } = await setup();
    confirmAnswer = false;
    c['remove'](LIST[1]);
    expect(confirmSpy).toHaveBeenCalledWith('Excluir o servidor srv-app02?');
    http.expectNone('/api/servers/2');

    confirmAnswer = true;
    c['remove'](LIST[1]);
    const req = http.expectOne('/api/servers/2');
    expect(req.request.method).toBe('DELETE');
    req.flush(null, { status: 204, statusText: 'No Content' });
    http.expectOne('/api/servers').flush([LIST[0]]);
    await fixture.whenStable();
    expect(c['servers']().length).toBe(1);
  });
});
