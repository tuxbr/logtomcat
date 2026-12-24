import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { MatDialog } from '@angular/material/dialog';
import { MatSnackBar } from '@angular/material/snack-bar';
import { of } from 'rxjs';
import { CONFIRM } from '../core/dialogs';
import { ServerAction, ServerSummary } from '../core/models';
import { ServerDialogComponent } from './server-dialog.component';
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
  let dialogResult: boolean | undefined;
  const confirmSpy = vi.fn((_: string) => confirmAnswer);
  const dialogOpenSpy = vi.fn((_component: unknown, _config?: unknown) => ({
    afterClosed: () => of(dialogResult),
  }));

  async function setup() {
    confirmAnswer = true;
    dialogResult = undefined;
    confirmSpy.mockClear();
    dialogOpenSpy.mockClear();
    TestBed.configureTestingModule({
      imports: [ServersComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: CONFIRM, useValue: confirmSpy },
        { provide: MatDialog, useValue: { open: dialogOpenSpy } },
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

  it('lista servidores com status e tipo', async () => {
    const { el } = await setup();
    const headers = Array.from(el.querySelectorAll('tr.mat-mdc-header-row th')).map((th) => th.textContent?.trim());
    expect(headers).toContain('Tipo');
    expect(headers).toContain('Grupos');
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('srv-app01');
    expect(rows[0].textContent).toContain('Online');
    expect(rows[0].textContent).toContain('Tomcat');
    expect(rows[1].textContent).toContain('Offline');
    expect(rows[1].textContent).toContain('Docker');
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

  it('Novo servidor abre modal e recarrega a lista somente ao salvar', async () => {
    const { fixture, el } = await setup();
    const newBtn = Array.from(el.querySelectorAll('header button')).find((b) =>
      b.textContent?.includes('Novo servidor'),
    ) as HTMLButtonElement;

    dialogResult = false;
    newBtn.click();
    expect(dialogOpenSpy).toHaveBeenCalledWith(
      ServerDialogComponent,
      expect.objectContaining({ data: { server: null, groups: GROUPS } }),
    );
    http.expectNone('/api/servers');

    dialogResult = true;
    newBtn.click();
    http.expectOne('/api/servers').flush(LIST);
    await fixture.whenStable();
  });

  it('Editar abre modal com o servidor selecionado e recarrega ao salvar', async () => {
    const { fixture, c } = await setup();
    dialogResult = true;
    c['startEdit'](LIST[0]);
    expect(dialogOpenSpy).toHaveBeenCalledWith(
      ServerDialogComponent,
      expect.objectContaining({ data: { server: LIST[0], groups: GROUPS } }),
    );
    http.expectOne('/api/servers').flush(LIST);
    await fixture.whenStable();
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

  it('a tabela mostra a tag só de quem tem categoria', async () => {
    const { fixture, c, el } = await setup();
    c['servers'].set([{ ...LIST[0], category: 'HOMOLOGACAO' }, LIST[1]]);
    await fixture.whenStable();
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows[0].querySelector('.cat-tag')?.textContent?.trim()).toBe('Homologação');
    expect(rows[1].querySelector('.cat-tag')).toBeNull();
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
  
  it('a tabela mostra a tag só de quem tem categoria e placeholder para colunas vazias', async () => {
    const { fixture, c, el } = await setup();
    c['servers'].set([{ ...LIST[0], category: 'HOMOLOGACAO' }, LIST[1]]);
    await fixture.whenStable();
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows[0].querySelector('.cat-tag')?.textContent?.trim()).toBe('Homologação');
    expect(rows[1].querySelector('.cat-tag')).toBeNull();
    const cells = Array.from(rows[1].querySelectorAll('td')).map((td) => td.textContent?.trim());
    expect(cells[2]).toBe('—');
    expect(cells[5]).toBe('—');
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
    c['categoryFilter'].set('PRODUCAO');
    await fixture.whenStable();
    (el.querySelector('.filters button') as HTMLButtonElement).click();
    await fixture.whenStable();
    expect(c['query']()).toBe('');
    expect(c['statusFilter']()).toBeNull();
    expect(c['typeFilter']()).toBeNull();
    expect(c['categoryFilter']()).toBeNull();
    expect(el.querySelectorAll('tr.mat-mdc-row:not(.mat-mdc-no-data-row)').length).toBe(3);
  });

  it('filtra servidores por categoria e por sem categoria', async () => {
    const { fixture, c, el } = await setup();
    c['servers'].set([
      { ...LIST[0], category: 'PRODUCAO' },
      { ...LIST[1], category: null },
      {
        id: 3,
        name: 'srv-hom',
        baseUrl: 'http://c:8080/logagent',
        type: 'TOMCAT',
        status: 'ONLINE',
        category: 'HOMOLOGACAO',
        actions: ALL,
      },
    ]);
    await fixture.whenStable();

    c['categoryFilter'].set('HOMOLOGACAO');
    await fixture.whenStable();
    let rows = el.querySelectorAll('tr.mat-mdc-row:not(.mat-mdc-no-data-row)');
    expect(rows.length).toBe(1);
    expect(rows[0].textContent).toContain('srv-hom');

    c['categoryFilter'].set('NONE');
    await fixture.whenStable();
    rows = el.querySelectorAll('tr.mat-mdc-row:not(.mat-mdc-no-data-row)');
    expect(rows.length).toBe(1);
    expect(rows[0].textContent).toContain('srv-app02');

    c['categoryFilter'].set(null);
    await fixture.whenStable();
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
