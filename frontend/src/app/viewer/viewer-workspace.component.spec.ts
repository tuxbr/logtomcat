import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { By } from '@angular/platform-browser';
import { ServerAction, ServerSummary } from '../core/models';
import { EVENT_SOURCE_FACTORY } from './live-stream.service';
import { FakeEventSource } from './fake-event-source';
import { ViewerComponent } from './viewer.component';
import { MAX_TABS, ViewerWorkspaceComponent } from './viewer-workspace.component';

const ALL: ServerAction[] = ['VIEW', 'SEARCH', 'STREAM', 'DOWNLOAD'];
const SERVERS: ServerSummary[] = [
  { id: 1, name: 'srv-tomcat', baseUrl: 'http://a:8080/logagent', tomcatVersion: '10', type: 'TOMCAT', status: 'ONLINE', actions: ALL },
  { id: 2, name: 'srv-docker', baseUrl: 'http://b:8080', type: 'DOCKER', status: 'ONLINE', actions: ALL },
];

type Viewer = ViewerComponent & Record<string, any>;
type Workspace = ViewerWorkspaceComponent & Record<string, any>;

describe('ViewerWorkspaceComponent', () => {
  Element.prototype.scrollTo ??= () => {};

  let http: HttpTestingController;

  async function setup() {
    FakeEventSource.instances = [];
    TestBed.configureTestingModule({
      imports: [ViewerWorkspaceComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: EVENT_SOURCE_FACTORY, useValue: (url: string) => new FakeEventSource(url) },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(ViewerWorkspaceComponent);
    fixture.detectChanges();
    http.expectOne('/api/servers').flush(SERVERS);
    await fixture.whenStable();

    const el = fixture.nativeElement as HTMLElement;
    const ws = fixture.componentInstance as Workspace;
    const viewers = () => fixture.debugElement.queryAll(By.directive(ViewerComponent)).map((d) => d.componentInstance as Viewer);
    const tabs = () => Array.from(el.querySelectorAll<HTMLElement>('.tab'));
    const visiblePanes = () => Array.from(el.querySelectorAll<HTMLElement>('.pane:not([hidden])'));
    const addBtn = () => el.querySelector<HTMLButtonElement>('.tab-add')!;
    const splitBtn = () => el.querySelector<HTMLButtonElement>('.split-toggle')!;
    const press = async (key: string, init: KeyboardEventInit = {}) => {
      const ev = new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true, ...init });
      document.dispatchEvent(ev);
      await fixture.whenStable();
      return ev;
    };
    return { fixture, el, ws, viewers, tabs, visiblePanes, addBtn, splitBtn, press };
  }

  afterEach(() => http.verify());

  it('compartilha uma única consulta /api/servers entre todas as abas e recarrega quando uma aba pede', async () => {
    const { fixture, addBtn, viewers, el } = await setup();
    addBtn().click();
    await fixture.whenStable();
    expect(viewers().length).toBe(2);
    // nenhuma consulta extra a /api/servers ao abrir nova aba
    http.expectNone('/api/servers');

    (el.querySelector('.pane:not([hidden]) .server-reload') as HTMLButtonElement).click();
    await fixture.whenStable();
    http.expectOne('/api/servers').flush([...SERVERS, { ...SERVERS[0], id: 3, name: 'srv-novo' }]);
    await fixture.whenStable();
    expect(viewers()[0]['servers']().map((s: ServerSummary) => s.id)).toContain(3);
    expect(viewers()[1]['servers']().map((s: ServerSummary) => s.id)).toContain(3);
  });

  it('abre abas até MAX_TABS, preserva stream ao alternar e encerra stream ao fechar aba', async () => {
    const { fixture, viewers, tabs, visiblePanes, addBtn, press } = await setup();
    expect(tabs().length).toBe(1);
    expect(tabs()[0].querySelector('.tab-close')).toBeNull();

    // abre stream na aba 1
    viewers()[0]['selectServer'](1);
    http.expectOne('/api/servers/1/files').flush([{ name: 'catalina.out', size: 10, lastModified: 1 }]);
    await fixture.whenStable();
    http
      .expectOne((r) => r.url === '/api/servers/1/files/catalina.out/tail')
      .flush({ lines: ['2026-12-25 10:00:00 ERROR falha'] });
    await fixture.whenStable();

    expect(FakeEventSource.open.length).toBe(1);
    expect(tabs()[0].textContent).toContain('srv-tomcat › catalina.out');
    expect(tabs()[0].querySelector('.tab-err')?.textContent?.trim()).toBe('1');

    // abre aba 2 por Alt+T: stream da aba 1 continua aberto
    const ev = await press('t', { altKey: true });
    expect(ev.defaultPrevented).toBe(true);
    expect(tabs().length).toBe(2);
    expect(visiblePanes().length).toBe(1);
    expect(FakeEventSource.open.length).toBe(1);
    expect(tabs()[1].textContent).toContain('Nova aba');

    // abre stream na aba 2 (Docker)
    viewers()[1]['selectServer'](2);
    http.expectOne('/api/servers/2/files').flush([{ name: 'api-pagamentos', size: 10, lastModified: 1 }]);
    await fixture.whenStable();
    http.expectOne((r) => r.url === '/api/servers/2/files/api-pagamentos/tail').flush({ lines: [] });
    await fixture.whenStable();
    expect(FakeEventSource.open.length).toBe(2);

    // respeita MAX_TABS
    while (tabs().length < MAX_TABS) {
      addBtn().click();
      await fixture.whenStable();
    }
    expect(addBtn().disabled).toBe(true);
    await press('t', { altKey: true });
    expect(tabs().length).toBe(MAX_TABS);

    // fechar aba 1 encerra o EventSource dela mantendo o da aba 2 aberto
    (tabs()[0].querySelector('.tab-close') as HTMLButtonElement).click();
    await fixture.whenStable();
    expect(tabs().length).toBe(MAX_TABS - 1);
    expect(FakeEventSource.instances[0].closed).toBe(true);
    expect(FakeEventSource.open.length).toBe(1);
    expect(FakeEventSource.open[0].url).toBe('/api/servers/2/files/api-pagamentos/stream');
  });

  it('Split View (Lado a lado / Alt+D) cria 2ª aba automaticamente, exibe dois painéis, inverte e sai limpando corretamente', async () => {
    const { fixture, el, ws, tabs, visiblePanes, splitBtn, press } = await setup();
    expect(visiblePanes().length).toBe(1);
    expect(el.querySelector('.splitter')).toBeNull();

    // 1 clique em Lado a lado com 1 aba já cria a 2ª aba e abre os dois painéis
    splitBtn().click();
    await fixture.whenStable();
    expect(tabs().length).toBe(2);
    expect(visiblePanes().length).toBe(2);
    expect(el.querySelector('.splitter')).not.toBeNull();
    expect(tabs()[0].querySelector('.slot')?.textContent?.trim()).toBe('E');
    expect(tabs()[1].querySelector('.slot')?.textContent?.trim()).toBe('D');
    expect(ws['activeTabId']()).toBe(2);

    // inverter painéis troca esquerda e direita sem destruir instâncias
    (el.querySelector('button[aria-label="Inverter painéis"]') as HTMLButtonElement).click();
    await fixture.whenStable();
    expect(ws['leftTabId']()).toBe(2);
    expect(ws['rightTabId']()).toBe(1);

    // fechar uma das 2 abas no split volta para visualização única
    (tabs()[1].querySelector('.tab-close') as HTMLButtonElement).click();
    await fixture.whenStable();
    expect(ws['split']()).toBe(false);
    expect(tabs().length).toBe(1);
    expect(visiblePanes().length).toBe(1);

    // Alt+D reativa split e Alt+D de novo desativa preservando ambas as abas
    const evOn = await press('d', { altKey: true });
    expect(evOn.defaultPrevented).toBe(true);
    expect(ws['split']()).toBe(true);
    expect(tabs().length).toBe(2);

    await press('d', { altKey: true });
    expect(ws['split']()).toBe(false);
    expect(tabs().length).toBe(2);
    expect(visiblePanes().length).toBe(1);
  });

  it('no Split View apenas o painel ativo responde aos atalhos de teclado', async () => {
    const { fixture, el, ws, splitBtn, press } = await setup();
    document.body.appendChild(el);
    try {
      splitBtn().click();
      await fixture.whenStable();
      // painel direito (aba 2) está ativo
      expect(ws['activeTabId']()).toBe(2);
      const panes = Array.from(el.querySelectorAll<HTMLElement>('.pane'));
      const leftInput = panes[0].querySelector('.server-select input');
      const rightInput = panes[1].querySelector('.server-select input');

      await press('s', { altKey: true });
      expect(document.activeElement).toBe(rightInput);
      expect(document.activeElement).not.toBe(leftInput);

      // focar painel esquerdo redireciona o atalho para ele
      panes[0].dispatchEvent(new Event('pointerdown', { bubbles: true }));
      await fixture.whenStable();
      expect(ws['activeTabId']()).toBe(1);

      await press('s', { altKey: true });
      expect(document.activeElement).toBe(leftInput);
    } finally {
      el.remove();
    }
  });
});
