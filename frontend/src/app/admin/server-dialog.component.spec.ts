import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { AccessGroup, ServerAction, ServerSummary } from '../core/models';
import { ServerDialogComponent, ServerDialogData } from './server-dialog.component';

type C = ServerDialogComponent & Record<string, any>;

const ALL: ServerAction[] = ['VIEW', 'SEARCH', 'STREAM', 'DOWNLOAD'];
const TOMCAT_SRV: ServerSummary = {
  id: 1,
  name: 'srv-app01',
  baseUrl: 'http://a:8080/logagent',
  tomcatVersion: '10',
  type: 'TOMCAT',
  status: 'ONLINE',
  actions: ALL,
};
const DOCKER_SRV: ServerSummary = {
  id: 2,
  name: 'srv-app02',
  baseUrl: 'http://b:8080/logagent',
  type: 'DOCKER',
  status: 'OFFLINE',
  actions: ALL,
};
const GROUPS: AccessGroup[] = [
  { id: 1, name: 'Infra', description: null, actions: ALL, servers: [], users: [], profiles: [], active: true },
];

describe('ServerDialogComponent', () => {
  let http: HttpTestingController;

  async function setup(server: ServerSummary | null = null, groups: AccessGroup[] = GROUPS) {
    const close = vi.fn();
    TestBed.configureTestingModule({
      imports: [ServerDialogComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: MAT_DIALOG_DATA, useValue: { server, groups } satisfies ServerDialogData },
        { provide: MatDialogRef, useValue: { close } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(ServerDialogComponent);
    await fixture.whenStable();
    return {
      fixture,
      c: fixture.componentInstance as C,
      el: fixture.nativeElement as HTMLElement,
      close,
    };
  }

  afterEach(() => http.verify());

  it('começa com o campo Tipo (padrão Tomcat) e termina com a seção Controle de acesso / Grupos', async () => {
    const { c, el } = await setup();
    expect(c['type']()).toBe('TOMCAT');
    expect(el.querySelector('h2')?.textContent?.trim()).toBe('Novo servidor');
    const labels = Array.from(el.querySelectorAll('mat-label')).map((l) => l.textContent?.trim());
    expect(labels[0]).toBe('Tipo');
    expect(labels[1]).toBe('Versão do Tomcat');
    expect(labels[labels.length - 1]).toBe('Grupos');
    const access = el.querySelector('section.access');
    expect(access?.querySelector('.section-title')?.textContent?.trim()).toBe('Controle de acesso');
    expect(access?.textContent).toContain('Grupos');
    expect(el.textContent).not.toContain('Acesso direto');
  });

  it('com Docker o campo de versão some, o placeholder muda e o envio leva type DOCKER sem versão', async () => {
    const { fixture, c, el, close } = await setup();
    c['tomcatVersion'].set('10');
    c['setType']('DOCKER');
    await fixture.whenStable();
    expect(el.textContent).not.toContain('Versão do Tomcat');
    const urlInput = el.querySelector('input[placeholder*="logagent-docker"]');
    expect(urlInput).not.toBeNull();

    c['name'].set('srv-docker');
    c['baseUrl'].set('http://d:8080');
    c['token'].set('t');
    c['save']();
    const req = http.expectOne('/api/servers');
    expect(req.request.body.type).toBe('DOCKER');
    expect(req.request.body.tomcatVersion).toBe('');
    req.flush(DOCKER_SRV);
    await fixture.whenStable();
    expect(close).toHaveBeenCalledWith(true);
  });

  it('salvar novo exige nome, URL e token', async () => {
    const { fixture, c, close } = await setup();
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
      type: 'TOMCAT',
      tomcatVersion: '',
      token: 'segredo',
      category: null,
      groupIds: [],
    });
    req.flush({ id: 3, name: 'srv-novo', baseUrl: 'http://c:8080/logagent', status: 'ONLINE', actions: ALL });
    await fixture.whenStable();
    expect(close).toHaveBeenCalledWith(true);
  });

  it('editar com token vazio envia token vazio (mantém o atual) e carrega categoria e grupos', async () => {
    const { fixture, c, el, close } = await setup({
      ...TOMCAT_SRV,
      category: 'PRODUCAO',
      groups: [{ id: 7, name: 'Infra' }],
    });
    expect(el.querySelector('h2')?.textContent?.trim()).toBe('Editar servidor');
    expect(c['name']()).toBe('srv-app01');
    expect(c['token']()).toBe('');
    expect(c['category']()).toBe('PRODUCAO');
    expect(c['groupIds']()).toEqual([7]);
    expect(c['canSave']()).toBe(true);

    c['category'].set('TESTE');
    c['groupIds'].set([1]);
    c['save']();
    const req = http.expectOne('/api/servers/1');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({
      name: 'srv-app01',
      baseUrl: 'http://a:8080/logagent',
      type: 'TOMCAT',
      tomcatVersion: '10',
      token: '',
      category: 'TESTE',
      groupIds: [1],
    });
    req.flush(TOMCAT_SRV);
    await fixture.whenStable();
    expect(close).toHaveBeenCalledWith(true);
  });

  it('editar um servidor Docker envia type DOCKER no PUT', async () => {
    const { fixture, c, close } = await setup(DOCKER_SRV);
    expect(c['type']()).toBe('DOCKER');
    c['save']();
    const req = http.expectOne('/api/servers/2');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body.type).toBe('DOCKER');
    req.flush(DOCKER_SRV);
    await fixture.whenStable();
    expect(close).toHaveBeenCalledWith(true);
  });

  it('mostra erros de validação e conflito dentro do modal sem fechar', async () => {
    const { fixture, c, el, close } = await setup(DOCKER_SRV);
    c['setType']('TOMCAT');
    c['save']();
    http.expectOne('/api/servers/2').flush(
      { error: 'SERVER_HAS_CONTAINER_RESTRICTIONS' },
      { status: 409, statusText: 'Conflict' },
    );
    await fixture.whenStable();
    expect(close).not.toHaveBeenCalled();
    expect(el.textContent).toContain(
      'Este servidor tem containers ocultos em grupos. Mostre todos os containers nesses grupos antes de mudar o tipo.',
    );

    c['save']();
    http.expectOne('/api/servers/2').flush({ error: 'NAME_TAKEN' }, { status: 409, statusText: 'Conflict' });
    await fixture.whenStable();
    expect(el.textContent).toContain('Já existe um servidor com esse nome');

    c['save']();
    http.expectOne('/api/servers/2').flush({ error: 'INVALID_URL' }, { status: 400, statusText: 'Bad Request' });
    await fixture.whenStable();
    expect(el.textContent).toContain('URL inválida');
  });

  it('Testar conexão no formulário de novo servidor envia URL e token sem gravar', async () => {
    const { fixture, c, el } = await setup();
    c['baseUrl'].set(' http://c:8080/logagent ');
    expect(c['canTestForm']()).toBe(false);
    c['token'].set('segredo');
    expect(c['canTestForm']()).toBe(true);
    c['testForm']();
    const req = http.expectOne('/api/servers/test');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ id: null, baseUrl: 'http://c:8080/logagent', token: 'segredo' });
    req.flush({ ok: true, info: { serverInfo: 'Apache Tomcat/10.1.63' } });
    await fixture.whenStable();
    expect(el.querySelector('.form-test')?.textContent).toContain('OK: Apache Tomcat/10.1.63');
  });

  it('Testar conexão ao editar aceita token vazio e mostra a falha', async () => {
    const { fixture, c, el } = await setup(TOMCAT_SRV);
    expect(c['canTestForm']()).toBe(true);
    c['testForm']();
    const req = http.expectOne('/api/servers/test');
    expect(req.request.body).toEqual({ id: 1, baseUrl: 'http://a:8080/logagent', token: '' });
    req.flush({ ok: false, error: 'Agente inacessível' });
    await fixture.whenStable();
    expect(el.querySelector('.form-test')?.textContent).toContain('Falhou: Agente inacessível');
  });

  it('Cancelar fecha o modal sem salvar', async () => {
    const { el, close } = await setup();
    const btn = Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Cancelar') as HTMLButtonElement;
    btn.click();
    expect(close).toHaveBeenCalledWith(false);
  });
});
