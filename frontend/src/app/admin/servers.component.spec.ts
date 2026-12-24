import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { MatSnackBar } from '@angular/material/snack-bar';
import { CONFIRM } from '../core/dialogs';
import { ServerAction, ServerSummary } from '../core/models';
import { ServersComponent } from './servers.component';

type C = ServersComponent & Record<string, any>;

const ALL: ServerAction[] = ['VIEW', 'SEARCH', 'STREAM', 'DOWNLOAD'];
const LIST: ServerSummary[] = [
  { id: 1, name: 'srv-app01', baseUrl: 'http://a:8080/logagent', tomcatVersion: '10', type: 'TOMCAT', status: 'ONLINE', actions: ALL },
  { id: 2, name: 'srv-app02', baseUrl: 'http://b:8080/logagent', type: 'DOCKER', status: 'OFFLINE', actions: ALL },
];

const GROUPS = [{ id: 1, name: 'Infra' }];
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
    await fixture.whenStable();
    return { fixture, c: fixture.componentInstance as C, el: fixture.nativeElement as HTMLElement };
  }

  afterEach(() => http.verify());

  it('marca grupo que restringe containers do servidor', async () => {
    const { fixture, el } = await setup();
    const c = fixture.componentInstance as C;
    c['servers'].set([
      { ...LIST[1], groups: [{ id: 1, name: 'Infra', partial: true }, { id: 2, name: 'Livre', partial: false }] },
    ]);
    await fixture.whenStable();
    const text = el.querySelector('tr.mat-mdc-row')!.textContent ?? '';
    expect(text).toContain('Infra (oculta containers)');
    expect(text).not.toContain('Livre (oculta containers)');
  });

  it('mostra erro ao mudar tipo de servidor com containers ocultos', async () => {
    const { fixture, c, el } = await setup();
    c['startEdit'](LIST[1]);
    c['setType']('TOMCAT');
    c['save']();
    http.expectOne('/api/servers/2').flush(
      { error: 'SERVER_HAS_CONTAINER_RESTRICTIONS' },
      { status: 409, statusText: 'Conflict' },
    );
    await fixture.whenStable();
    expect(el.textContent).toContain('Este servidor tem containers ocultos em grupos. Mostre todos os containers nesses grupos antes de mudar o tipo.');
  });

  it('lista servidores com status', async () => {
    const { el } = await setup();
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('srv-app01');
    expect(rows[0].textContent).toContain('Online');
    expect(rows[1].textContent).toContain('Offline');
  });

  it('servidor desativado aparece como Desativado com o botão Ativar', async () => {
    const { fixture, c, el } = await setup();
    c['servers'].set([{ ...LIST[0], status: 'DISABLED', active: false }]);
    await fixture.whenStable();
    const row = el.querySelector('tr.mat-mdc-row')!;
    expect(row.classList).toContain('inativo');
    expect(row.textContent).toContain('Desativado');
    (row.querySelector('button.more') as HTMLButtonElement).click();
    await fixture.whenStable();
    const menu = document.querySelector('.mat-mdc-menu-panel')!.textContent ?? '';
    expect(menu).toContain('Ativar');
    expect(menu).not.toContain('Desativar');
  });

  it('as ações ficam num menu por linha, sem coluna Conexão', async () => {
    const { fixture, el } = await setup();
    const headers = Array.from(el.querySelectorAll('tr.mat-mdc-header-row th')).map((th) => th.textContent?.trim());
    expect(headers).not.toContain('Conexão');
    const row = el.querySelector('tr.mat-mdc-row')!;
    expect(row.textContent).not.toContain('Editar');
    (row.querySelector('button.more') as HTMLButtonElement).click();
    await fixture.whenStable();
    const items = Array.from(document.querySelectorAll('.mat-mdc-menu-panel [mat-menu-item]')).map((b) =>
      b.textContent?.trim(),
    );
    expect(items).toEqual(['Testar conexão', 'Editar', 'Desativar', 'Excluir']);
  });

  it('desativar pede confirmação e chama PUT active=false', async () => {
    const { fixture, c, el } = await setup();
    confirmAnswer = false;
    c['toggleActive']({ ...LIST[0], active: true });
    expect(confirmSpy).toHaveBeenCalledWith(
      'Desativar o servidor srv-app01? Ele some para os usuários e as conexões abertas com ele são encerradas até que seja reativado.',
    );
    http.expectNone('/api/servers/1/active');

    confirmAnswer = true;
    c['toggleActive']({ ...LIST[0], active: true });
    const req = http.expectOne('/api/servers/1/active');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({ active: false });
    const disabled = { ...LIST[0], status: 'DISABLED' as const, active: false };
    req.flush(disabled);
    http.expectOne('/api/servers').flush([disabled]);
    await fixture.whenStable();
    expect(el.querySelector('tr.mat-mdc-row')!.textContent).toContain('Desativado');
  });

  it('ativar não pede confirmação e chama PUT active=true', async () => {
    const { fixture, c } = await setup();
    c['toggleActive']({ ...LIST[0], status: 'DISABLED', active: false });
    expect(confirmSpy).not.toHaveBeenCalled();
    const req = http.expectOne('/api/servers/1/active');
    expect(req.request.body).toEqual({ active: true });
    req.flush({ ...LIST[0], active: true });
    http.expectOne('/api/servers').flush(LIST);
    await fixture.whenStable();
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
      type: 'TOMCAT',
      tomcatVersion: '',
      token: 'segredo',
      category: null,
      groupIds: [],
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

  it('edição carrega grupos existentes', async () => {
    const { fixture, c } = await setup();
    c['startEdit']({ ...LIST[0], groups: [{ id: 7, name: 'Infra' }] });
    c['save']();
    const req = http.expectOne('/api/servers/1');
    expect(req.request.body.groupIds).toEqual([7]);
    req.flush(LIST[0]);
    http.expectOne('/api/servers').flush(LIST);
    await fixture.whenStable();
  });

  it('edição carrega e envia a categoria, e novo servidor começa sem', async () => {
    const { fixture, c } = await setup();
    c['startEdit']({ ...LIST[0], category: 'PRODUCAO' });
    expect(c['category']()).toBe('PRODUCAO');
    c['category'].set('TESTE');
    c['save']();
    const req = http.expectOne('/api/servers/1');
    expect(req.request.body.category).toBe('TESTE');
    req.flush(LIST[0]);
    http.expectOne('/api/servers').flush(LIST);
    await fixture.whenStable();
    c['startNew']();
    expect(c['category']()).toBeNull();
  });

  it('a tabela mostra a tag só de quem tem categoria', async () => {
    const { fixture, c, el } = await setup();
    c['servers'].set([{ ...LIST[0], category: 'HOMOLOGACAO' }, LIST[1]]);
    await fixture.whenStable();
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows[0].querySelector('.cat-tag')?.textContent?.trim()).toBe('Homologação');
    expect(rows[1].querySelector('.cat-tag')).toBeNull();
  });

  it('salva grupos', async () => {
    const { fixture, c } = await setup();
    c['startEdit'](LIST[0]);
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
      category: null,
      groupIds: [1],
    });
    req.flush(LIST[0]);
    http.expectOne('/api/servers').flush(LIST);
    await fixture.whenStable();
  });

  it('o formulário tem o select Tipo, padrão Tomcat, e a lista mostra a coluna Tipo', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(c['type']()).toBe('TOMCAT');
    expect(el.textContent).toContain('Tipo');
    expect(el.textContent).toContain('Versão do Tomcat');
    const headers = Array.from(el.querySelectorAll('tr.mat-mdc-header-row th')).map((th) => th.textContent?.trim());
    expect(headers).toContain('Tipo');
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows[0].textContent).toContain('Tomcat');
    expect(rows[1].textContent).toContain('Docker');
  });

  it('com Docker o campo de versão some e o envio leva type DOCKER sem versão', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['tomcatVersion'].set('10');
    c['type'].set('DOCKER');
    fixture.detectChanges();
    await fixture.whenStable();
    expect(el.textContent).not.toContain('Versão do Tomcat');
    c['name'].set('srv-docker');
    c['baseUrl'].set('http://d:8080/logagent');
    c['token'].set('t');
    c['save']();
    const req = http.expectOne('/api/servers');
    expect(req.request.body.type).toBe('DOCKER');
    expect(req.request.body.tomcatVersion).toBe('');
    req.flush(LIST[1]);
    http.expectOne('/api/servers').flush(LIST);
    await fixture.whenStable();
  });

  it('editar um servidor Docker envia type DOCKER no PUT', async () => {
    const { fixture, c } = await setup();
    c['startEdit'](LIST[1]);
    expect(c['type']()).toBe('DOCKER');
    c['save']();
    const req = http.expectOne('/api/servers/2');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body.type).toBe('DOCKER');
    req.flush(LIST[1]);
    http.expectOne('/api/servers').flush(LIST);
    await fixture.whenStable();
  });

  it('não há seção de acesso direto', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(el.textContent).toContain('Grupos');
    expect(el.textContent).not.toContain('Acesso direto');
    expect(el.textContent).not.toContain('Diretos');
    const headers = Array.from(el.querySelectorAll('tr.mat-mdc-header-row th')).map((th) => th.textContent?.trim());
    expect(headers).toContain('Grupos');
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

  it('Testar conexão mostra serverInfo ou a mensagem de erro num aviso', async () => {
    const { c } = await setup();
    const open = vi.spyOn(TestBed.inject(MatSnackBar), 'open');
    c['test'](LIST[0]);
    expect(open).toHaveBeenLastCalledWith('srv-app01: testando conexão…');
    http
      .expectOne('/api/servers/1/test')
      .flush({ ok: true, info: { serverInfo: 'Apache Tomcat/10.1.63', agentVersion: '1.0.0' } });
    expect(open).toHaveBeenLastCalledWith('srv-app01: OK: Apache Tomcat/10.1.63', 'Fechar', { duration: 6000 });
    c['test'](LIST[1]);
    http.expectOne('/api/servers/2/test').flush({ ok: false, error: 'Token recusado pelo agente' });
    expect(open).toHaveBeenLastCalledWith('srv-app02: Falhou: Token recusado pelo agente', 'Fechar', {});
  });

  it('Testar conexão no formulário de novo servidor envia URL e token sem gravar', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['baseUrl'].set(' http://c:8080/logagent ');
    expect(c['canTestForm']()).toBe(false);
    c['token'].set('segredo');
    expect(c['canTestForm']()).toBe(true);
    c['testForm']();
    const req = http.expectOne('/api/servers/test');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ id: null, baseUrl: 'http://c:8080/logagent', token: 'segredo' });
    req.flush({ ok: true, info: { serverInfo: 'Apache Tomcat/10.1.63' } });
    fixture.detectChanges();
    await fixture.whenStable();
    expect(el.querySelector('.form-test')?.textContent).toContain('OK: Apache Tomcat/10.1.63');
  });

  it('Testar conexão ao editar aceita token vazio e mostra a falha', async () => {
    const { fixture, c, el } = await setup();
    c['startEdit'](LIST[0]);
    expect(c['canTestForm']()).toBe(true);
    c['testForm']();
    const req = http.expectOne('/api/servers/test');
    expect(req.request.body).toEqual({ id: 1, baseUrl: 'http://a:8080/logagent', token: '' });
    req.flush({ ok: false, error: 'Agente inacessível' });
    fixture.detectChanges();
    await fixture.whenStable();
    expect(el.querySelector('.form-test')?.textContent).toContain('Falhou: Agente inacessível');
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

  it('filtra servidores por nome e URL ignorando maiúsculas e espaços', async () => {
    const { fixture, el } = await setup();
    const input = el.querySelector('input[type="search"]') as HTMLInputElement;
    expect(input).not.toBeNull();

    input.value = '  APP02 ';
    input.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    let rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows.length).toBe(1);
    expect(rows[0].textContent).toContain('srv-app02');

    input.value = 'http://a:8080';
    input.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows.length).toBe(1);
    expect(rows[0].textContent).toContain('srv-app01');

    input.value = '';
    input.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(2);
  });

  it('mostra aviso quando a busca não encontra servidores ou a lista está vazia', async () => {
    const { fixture, c, el } = await setup();
    c['query'].set('inexistente');
    await fixture.whenStable();
    expect(el.querySelectorAll('tr.mat-mdc-row:not(.mat-mdc-no-data-row)').length).toBe(0);
    expect(el.querySelector('tr.mat-mdc-no-data-row')?.textContent?.trim()).toBe('Nenhum servidor encontrado.');

    c['query'].set('');
    c['servers'].set([]);
    await fixture.whenStable();
    expect(el.querySelector('tr.mat-mdc-no-data-row')?.textContent?.trim()).toBe('Nenhum servidor cadastrado.');
  });

  it('filtra servidores por status, por tipo e combinando os filtros com Limpar', async () => {
    const { fixture, c, el } = await setup();
    const disabled: ServerSummary = {
      id: 3,
      name: 'srv-app03',
      baseUrl: 'http://c:8080/logagent',
      type: 'TOMCAT',
      status: 'DISABLED',
      active: false,
      actions: ALL,
    };
    c['servers'].set([...LIST, disabled]);
    await fixture.whenStable();
    expect(el.querySelectorAll('tr.mat-mdc-row:not(.mat-mdc-no-data-row)').length).toBe(3);
    expect(el.querySelector('.filters button')).toBeNull();

    c['statusFilter'].set('DISABLED');
    await fixture.whenStable();
    let rows = el.querySelectorAll('tr.mat-mdc-row:not(.mat-mdc-no-data-row)');
    expect(rows.length).toBe(1);
    expect(rows[0].textContent).toContain('srv-app03');

    c['statusFilter'].set(null);
    c['typeFilter'].set('DOCKER');
    await fixture.whenStable();
    rows = el.querySelectorAll('tr.mat-mdc-row:not(.mat-mdc-no-data-row)');
    expect(rows.length).toBe(1);
    expect(rows[0].textContent).toContain('srv-app02');

    // Combinação que não bate com nenhum servidor
    c['statusFilter'].set('ONLINE');
    await fixture.whenStable();
    expect(el.querySelectorAll('tr.mat-mdc-row:not(.mat-mdc-no-data-row)').length).toBe(0);
    expect(el.querySelector('tr.mat-mdc-no-data-row')?.textContent?.trim()).toBe('Nenhum servidor encontrado.');

    // Botão Limpar restaura todos os filtros
    c['query'].set('srv');
    await fixture.whenStable();
    (el.querySelector('.filters button') as HTMLButtonElement).click();
    await fixture.whenStable();
    expect(c['query']()).toBe('');
    expect(c['statusFilter']()).toBeNull();
    expect(c['typeFilter']()).toBeNull();
    expect(el.querySelectorAll('tr.mat-mdc-row:not(.mat-mdc-no-data-row)').length).toBe(3);
  });

  it('mostra travessão nas células vazias de categoria e versão do Tomcat', async () => {
    const { fixture, c, el } = await setup();
    c['servers'].set([
      { ...LIST[0], category: 'PRODUCAO', tomcatVersion: '10' },
      { ...LIST[1], category: null, tomcatVersion: '' },
    ]);
    await fixture.whenStable();
    const rows = el.querySelectorAll('tr.mat-mdc-row:not(.mat-mdc-no-data-row)');
    const firstCells = Array.from(rows[0].querySelectorAll('td')).map((td) => td.textContent?.trim());
    const secondCells = Array.from(rows[1].querySelectorAll('td')).map((td) => td.textContent?.trim());
    expect(firstCells[2]).toBe('Produção');
    expect(firstCells[5]).toBe('10');
    expect(secondCells[2]).toBe('—');
    expect(secondCells[5]).toBe('—');
  });
});
