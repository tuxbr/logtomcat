import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { AuthService } from '../core/auth.service';
import { ServerAction, ServerSummary } from '../core/models';
import { todayLogName } from './log-format';
import { EVENT_SOURCE_FACTORY } from './live-stream.service';
import { FakeEventSource } from './fake-event-source';
import { MAX_LIVE_LINES, ViewerComponent } from './viewer.component';

const ALL: ServerAction[] = ['VIEW', 'SEARCH', 'STREAM', 'DOWNLOAD'];
const SERVERS: ServerSummary[] = [
  { id: 1, name: 'srv-app01', baseUrl: 'http://a:8080/logagent', tomcatVersion: '10', type: 'TOMCAT', status: 'ONLINE', actions: ALL },
  { id: 2, name: 'srv-app02', baseUrl: 'http://b:8080/logagent', tomcatVersion: '9', type: 'TOMCAT', status: 'OFFLINE', actions: ALL },
];
const DOCKER: ServerSummary = { id: 3, name: 'srv-dk', baseUrl: 'http://d:8080/logagent', type: 'DOCKER', status: 'ONLINE', actions: ALL };

/** Acesso aos membros protegidos do componente nos testes. */
type Viewer = ViewerComponent & Record<string, any>;

describe('ViewerComponent', () => {
  // jsdom não implementa Element.scrollTo, usado pelo viewport virtual
  Element.prototype.scrollTo ??= () => {};

  let http: HttpTestingController;

  async function setup() {
    FakeEventSource.instances = [];
    TestBed.configureTestingModule({
      imports: [ViewerComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: EVENT_SOURCE_FACTORY, useValue: (url: string) => new FakeEventSource(url) },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(ViewerComponent);
    fixture.detectChanges();
    http.expectOne('/api/servers').flush(SERVERS);
    await fixture.whenStable();
    return { fixture, c: fixture.componentInstance as Viewer, el: fixture.nativeElement as HTMLElement };
  }

  const today = todayLogName(new Date());
  const files = (...names: string[]) => names.map((name) => ({ name, size: 10, lastModified: 1 }));
  const expectTail = (serverId: number, file: string): TestRequest =>
    http.expectOne((r) => r.url === `/api/servers/${serverId}/files/${encodeURIComponent(file)}/tail`);

  afterEach(() => http.verify());

  it('botão de atualizar recarrega os servidores e fica desabilitado enquanto carrega', async () => {
    const { fixture, c, el } = await setup();
    const btn = el.querySelector('.server-reload') as HTMLButtonElement;
    btn.click();
    await fixture.whenStable();
    expect(c['serversLoading']()).toBe(true);
    expect(btn.disabled).toBe(true);
    expect(btn.classList.contains('spinning')).toBe(true);
    http.expectOne('/api/servers').flush([...SERVERS, { ...SERVERS[0], id: 99, name: 'novo' }]);
    await fixture.whenStable();
    expect(c['serversLoading']()).toBe(false);
    expect(btn.disabled).toBe(false);
    expect(c['servers']().map((s: ServerSummary) => s.id)).toContain(99);
  });

  it('select de servidor agrupa por tipo quando há Tomcat e Docker e exibe tag de categoria', async () => {
    const { fixture, c, el } = await setup();
    c['servers'].set([
      { ...SERVERS[0], category: 'PRODUCAO' },
      { ...DOCKER, category: 'TESTE' },
    ]);
    await fixture.whenStable();

    const trigger = el.querySelector('.server-select input') as HTMLElement;
    trigger.click();
    await fixture.whenStable();

    const groupLabels = Array.from(document.querySelectorAll('.mat-mdc-optgroup-label')).map((g) => g.textContent?.trim());
    expect(groupLabels).toEqual(['Tomcat', 'Docker']);
    const tags = Array.from(document.querySelectorAll('mat-option .cat-tag')).map((t) => t.textContent?.trim());
    expect(tags).toEqual(['Produção', 'Teste']);

    const dockerOpt = Array.from(document.querySelectorAll<HTMLElement>('mat-option')).find((o) =>
      o.textContent?.includes('srv-dk'),
    )!;
    dockerOpt.click();
    await fixture.whenStable();
    expect(c['serverId']()).toBe(3);
    http.expectOne('/api/servers/3/files').flush(files('app-container'));
    await fixture.whenStable();
    expectTail(3, 'app-container').flush({ lines: [] });
  });

  describe('busca no campo de servidor', () => {
    const names = () => Array.from(document.querySelectorAll('mat-option .srv-opt-name')).map((o) => o.textContent?.trim());

    async function open() {
      const ctx = await setup();
      ctx.c['servers'].set([SERVERS[0], { ...SERVERS[1], name: 'Produção' }, DOCKER]);
      ctx.c['serverId'].set(3);
      await ctx.fixture.whenStable();
      const input = ctx.el.querySelector('.server-select input') as HTMLInputElement;
      input.focus();
      input.click();
      await ctx.fixture.whenStable();
      const type = async (v: string) => {
        input.value = v;
        input.dispatchEvent(new Event('input'));
        await ctx.fixture.whenStable();
        // o autocomplete marca o primeiro resultado em um setTimeout depois de a lista mudar
        await new Promise((r) => setTimeout(r));
        await ctx.fixture.whenStable();
      };
      const key = async (keyCode: number) => {
        input.dispatchEvent(new KeyboardEvent('keydown', { keyCode, bubbles: true } as KeyboardEventInit));
        await ctx.fixture.whenStable();
      };
      return { ...ctx, input, type, key };
    }

    it('abre com todos e filtra pelo nome sem diferenciar acento e maiúsculas', async () => {
      const { input, type } = await open();
      expect(input.value).toBe('srv-dk');
      expect(names()).toEqual(['srv-app01', 'Produção', 'srv-dk']);
      await type('PRODUCAO');
      expect(names()).toEqual(['Produção']);
      await type('xyz');
      expect(names()).toEqual([]);
      expect(document.querySelector('.server-empty')?.textContent).toContain('Nenhum servidor encontrado.');
    });

    it('busca só entre os servidores da categoria filtrada', async () => {
      const { fixture, c, el, input, type, key } = await open();
      await key(9);
      c['servers'].set([
        { ...SERVERS[0], category: 'PRODUCAO' },
        { ...SERVERS[1], category: 'TESTE' },
        { ...DOCKER, category: 'TESTE' },
      ]);
      await fixture.whenStable();
      (el.querySelector('.cat-filter') as HTMLButtonElement).click();
      await fixture.whenStable();
      const item = (text: string) =>
        Array.from(document.querySelectorAll<HTMLButtonElement>('.mat-mdc-menu-panel [mat-menu-item]')).find((b) =>
          b.textContent?.includes(text),
        )!;
      item('Produção').click();
      await fixture.whenStable();
      input.click();
      await fixture.whenStable();
      expect(input.value).toBe('srv-dk');
      expect(names()).toEqual(['srv-app01']);
      await type('app');
      expect(names()).toEqual(['srv-app01']);
      await type('app02');
      expect(names()).toEqual([]);
      expect(document.querySelector('.server-empty')?.textContent).toContain('Nenhum servidor encontrado.');
      item('Limpar filtro').click();
      await fixture.whenStable();
      // clicar no menu fecha a lista de servidores: abre e busca de novo
      input.click();
      await type('app02');
      expect(names()).toEqual(['srv-app02']);
    });

    it('Enter abre o primeiro resultado', async () => {
      const { c, input, type, key } = await open();
      await type('app');
      await key(13);
      expect(c['serverId']()).toBe(1);
      expect(input.value).toBe('srv-app01');
      expect(names()).toEqual([]);
      http.expectOne('/api/servers/1/files').flush([]);
    });

    it('sair sem escolher volta ao servidor aberto', async () => {
      const { c, input, type, key } = await open();
      await type('app');
      await key(9);
      expect(c['serverId']()).toBe(3);
      expect(input.value).toBe('srv-dk');
    });

    it('reescolher o servidor aberto não recarrega', async () => {
      const { input, type, key } = await open();
      await type('dk');
      await key(13);
      expect(input.value).toBe('srv-dk');
      http.expectNone('/api/servers/3/files');
    });
  });

  describe('busca no campo de arquivo/container', () => {
    const names = () =>
      Array.from(document.querySelectorAll('mat-option:not(.file-empty)')).map((o) => o.textContent?.trim());

    async function open(server: ServerSummary, list: string[]) {
      const ctx = await setup();
      ctx.c['servers'].set([server]);
      ctx.c['selectServer'](server.id);
      http.expectOne(`/api/servers/${server.id}/files`).flush(files(...list));
      await ctx.fixture.whenStable();
      http.match(() => true).forEach((r) => r.flush({ lines: [] }));
      await ctx.fixture.whenStable();
      const input = ctx.el.querySelector('.file input') as HTMLInputElement;
      input.focus();
      input.click();
      await ctx.fixture.whenStable();
      const type = async (v: string) => {
        input.value = v;
        input.dispatchEvent(new Event('input'));
        await ctx.fixture.whenStable();
        await new Promise((r) => setTimeout(r));
        await ctx.fixture.whenStable();
      };
      const key = async (keyCode: number) => {
        input.dispatchEvent(new KeyboardEvent('keydown', { keyCode, bubbles: true } as KeyboardEventInit));
        await ctx.fixture.whenStable();
      };
      return { ...ctx, input, type, key };
    }

    it('filtra os arquivos e Enter abre o primeiro resultado', async () => {
      const list = ['catalina.out', 'catalina.2026-12-24.log', 'catalina.2026-12-23.log'];
      const { c, input, type, key } = await open(SERVERS[0], list);
      expect(input.value).toBe('catalina.out');
      expect(names()).toEqual(list);
      await type('12-23');
      expect(names()).toEqual(['catalina.2026-12-23.log']);
      await key(13);
      expect(c['file']()).toBe('catalina.2026-12-23.log');
      expect(input.value).toBe('catalina.2026-12-23.log');
      expectTail(1, 'catalina.2026-12-23.log').flush({ lines: [] });
    });

    it('sem resultado avisa e sair mantém o container aberto sem recarregar', async () => {
      const { c, input, type, key } = await open(DOCKER, ['chatbot-api', 'jenkins-1']);
      const current = c['file']() as string;
      await type('xyz');
      expect(names()).toEqual([]);
      expect(document.querySelector('.file-empty')?.textContent).toContain('Nenhum container encontrado.');
      await key(9);
      expect(c['file']()).toBe(current);
      expect(input.value).toBe(current);
      await type(current);
      await key(13);
      expect(c['file']()).toBe(current);
    });

    it('servidor OFFLINE deixa o campo e a seta desabilitados', async () => {
      const { fixture, c, el } = await setup();
      c['selectServer'](2);
      await fixture.whenStable();
      expect((el.querySelector('.file input') as HTMLInputElement).disabled).toBe(true);
      expect((el.querySelector('.file .combo-arrow') as HTMLButtonElement).disabled).toBe(true);
    });
  });

  it('botão de filtro por categoria aparece após o atualizar servidores e filtra o select mantendo o servidor aberto', async () => {
    const { fixture, c, el } = await setup();
    c['servers'].set([
      { ...SERVERS[0], category: 'PRODUCAO' },
      { ...SERVERS[1], category: 'TESTE' },
      { ...DOCKER, category: 'PRODUCAO' },
    ]);
    c['selectServer'](2);
    await fixture.whenStable();

    const reloadBtn = el.querySelector('.server-reload')!;
    const filterHost = reloadBtn.nextElementSibling!;
    expect(filterHost.tagName.toLowerCase()).toBe('app-server-category-filter');

    const filterBtn = filterHost.querySelector('.cat-filter') as HTMLButtonElement;
    filterBtn.click();
    await fixture.whenStable();

    const prodOption = Array.from(document.querySelectorAll<HTMLButtonElement>('.mat-mdc-menu-panel [mat-menu-item]')).find(
      (b) => b.textContent?.includes('Produção'),
    )!;
    prodOption.click();
    await fixture.whenStable();

    // servidor aberto permanece aberto mesmo oculto pelo filtro
    expect(c['serverId']()).toBe(2);
    expect(c['server']()?.id).toBe(2);
    expect(c['filteredServers']().map((s: ServerSummary) => s.id)).toEqual([1, 3]);
  });

  it('expande a área do log pelo botão e volta pelo botão ou Esc', async () => {
    const { fixture, el } = await setup();
    const btn = el.querySelector('.expand') as HTMLButtonElement;
    const expanded = () => el.classList.contains('log-expanded');
    const escHint = () => el.querySelector('.esc-hint')?.textContent?.replace(/\s+/g, ' ').trim();
    expect(expanded()).toBe(false);
    expect(escHint()).toBeUndefined();

    btn.click();
    await fixture.whenStable();
    expect(expanded()).toBe(true);
    expect(escHint()).toBe('Pressione Esc para restaurar a tela');
    expect(btn.getAttribute('aria-label')).toBe('Restaurar área do log');

    btn.click();
    await fixture.whenStable();
    expect(expanded()).toBe(false);

    btn.click();
    await fixture.whenStable();
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await fixture.whenStable();
    expect(expanded()).toBe(false);
    expect(escHint()).toBeUndefined();
  });

  describe('teclas de atalho', () => {
    const optionCount = () => document.querySelectorAll('mat-option').length;
    const dialogs = () => document.querySelectorAll('app-shortcuts-dialog').length;

    async function open() {
      const ctx = await setup();
      const press = async (key: string, init: KeyboardEventInit = {}) => {
        const ev = new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true, ...init });
        (document.activeElement ?? document.body).dispatchEvent(ev);
        await ctx.fixture.whenStable();
        return ev;
      };
      const pickServer = async () => {
        ctx.c['selectServer'](1);
        http.expectOne('/api/servers/1/files').flush(files('a.log', 'b.log', 'c.log'));
        ctx.c['setMode']('tail');
        http.match((r) => r.url.endsWith('/tail'));
        await ctx.fixture.whenStable();
      };
      const serverInput = () => ctx.el.querySelector('.server-select input');
      const fileInput = () => ctx.el.querySelector('.file input');
      const expanded = () => ctx.el.classList.contains('log-expanded');
      document.body.appendChild(ctx.el);
      return { ...ctx, press, pickServer, serverInput, fileInput, expanded };
    }

    it('Alt+S foca o servidor e abre a lista', async () => {
      const { press, serverInput } = await open();
      const ev = await press('s', { altKey: true });
      expect(ev.defaultPrevented).toBe(true);
      expect(document.activeElement).toBe(serverInput());
      expect(optionCount()).toBe(2);
    });

    it('Alt+A e Alt+C abrem a lista de arquivos e fecham a de servidores', async () => {
      const { press, pickServer, fileInput } = await open();
      await pickServer();
      for (const key of ['a', 'C']) {
        await press('s', { altKey: true });
        expect(optionCount()).toBe(2);
        await press(key, { altKey: true });
        expect(document.activeElement).toBe(fileInput());
        expect(optionCount()).toBe(3);
      }
    });

    it('sem servidor escolhido Alt+A não faz nada, nem restaura o log', async () => {
      const { press, expanded } = await open();
      await press('m', { altKey: true });
      await press('a', { altKey: true });
      expect(expanded()).toBe(true);
      expect(optionCount()).toBe(0);
    });

    it('AltGr, Ctrl e a letra sozinha não disparam', async () => {
      const { press, expanded } = await open();
      await press('m');
      await press('m', { altKey: true, ctrlKey: true });
      await press('m', { ctrlKey: true });
      expect(expanded()).toBe(false);
    });

    it('Alt+M fecha a lista e alterna a área do log; segurar a tecla não fica alternando', async () => {
      const { press, expanded } = await open();
      await press('s', { altKey: true });
      await press('m', { altKey: true });
      expect(expanded()).toBe(true);
      expect(optionCount()).toBe(0);
      await press('m', { altKey: true, repeat: true });
      expect(expanded()).toBe(true);
      await press('m', { altKey: true });
      expect(expanded()).toBe(false);
    });

    it('escolher na lista, por clique ou Enter, tira o foco do campo', async () => {
      const { press, pickServer, serverInput, fileInput } = await open();
      await pickServer();
      const options = () => document.querySelectorAll<HTMLElement>('mat-option');

      await press('a', { altKey: true });
      options()[1].click();
      await new Promise((r) => setTimeout(r));
      expect(optionCount()).toBe(0);
      expect(document.activeElement).not.toBe(fileInput());
      http.match((r) => r.url.endsWith('/tail'));

      await press('s', { altKey: true });
      expect(document.activeElement).toBe(serverInput());
      await press('ArrowDown', { keyCode: 40 } as KeyboardEventInit);
      await press('Enter', { keyCode: 13 } as KeyboardEventInit);
      await new Promise((r) => setTimeout(r));
      expect(optionCount()).toBe(0);
      expect(document.activeElement).not.toBe(serverInput());
    });

    it.each([
      ['Enter', 13],
      ['Escape', 27],
    ])('%s sem item destacado fecha a lista e tira o foco do campo', async (key, keyCode) => {
      const { c, press, pickServer, serverInput, fileInput } = await open();
      await pickServer();
      const file = c['file']();
      for (const [shortcut, input] of [['s', serverInput()], ['a', fileInput()]] as const) {
        await press(shortcut, { altKey: true });
        expect(document.activeElement).toBe(input);
        await press(key, { keyCode } as KeyboardEventInit);
        await new Promise((r) => setTimeout(r));
        expect(optionCount()).toBe(0);
        expect(document.activeElement).not.toBe(input);
      }
      expect(c['serverId']()).toBe(1);
      expect(c['file']()).toBe(file);
    });

    it('com o log expandido Alt+S restaura e abre a lista', async () => {
      const { press, serverInput, expanded } = await open();
      await press('m', { altKey: true });
      await press('s', { altKey: true });
      expect(expanded()).toBe(false);
      expect(document.activeElement).toBe(serverInput());
      expect(optionCount()).toBe(2);
    });

    it('botão "?" do rodapé abre o modal de atalhos', async () => {
      const { fixture, el } = await open();
      (el.querySelector('.status .help') as HTMLButtonElement).click();
      await fixture.whenStable();
      expect(dialogs()).toBe(1);
    });

    it('F1 abre um único modal com os atalhos, que bloqueia os demais; Esc fecha só o modal', async () => {
      const { press, expanded } = await open();
      await press('m', { altKey: true });
      const ev = await press('F1');
      expect(ev.defaultPrevented).toBe(true);
      expect(dialogs()).toBe(1);
      const text = document.querySelector('app-shortcuts-dialog')!.textContent!;
      for (const k of ['Servidor', 'Container', 'F3', 'Shift+F3', 'Maximizar', 'Esc', 'F1']) expect(text).toContain(k);

      await press('F1');
      expect(dialogs()).toBe(1);
      await press('m', { altKey: true });
      expect(expanded()).toBe(true);

      await press('Escape', { keyCode: 27 } as KeyboardEventInit);
      await vi.waitFor(() => expect(dialogs()).toBe(0));
      expect(expanded()).toBe(true);
    });
  });

  it('não mostra servidor desativado (só o admin o recebe)', async () => {
    const { fixture, c } = await setup();
    c['loadServers']();
    http.expectOne('/api/servers').flush([
      { ...SERVERS[0], active: true },
      { ...SERVERS[1], status: 'DISABLED', active: false },
    ]);
    await fixture.whenStable();
    expect(c['servers']().map((s: ServerSummary) => s.id)).toEqual([SERVERS[0].id]);
  });

  it('ao escolher servidor carrega arquivos e seleciona catalina.out', async () => {
    const { fixture, c } = await setup();
    c['selectServer'](1);
    http.expectOne('/api/servers/1/files').flush(files('catalina.out', today, 'catalina.2026-01-01.log'));
    await fixture.whenStable();
    expect(c['file']()).toBe('catalina.out');
    expectTail(1, 'catalina.out').flush({ lines: ['a'] });
  });

  it('rodapé mostra o servidor junto do arquivo', async () => {
    const { fixture, c, el } = await setup();
    c['selectServer'](1);
    http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
    await fixture.whenStable();
    expectTail(1, 'catalina.out').flush({ lines: ['a'] });
    await fixture.whenStable();
    const origin = el.querySelector('.status .file-name') as HTMLElement;
    expect(origin.textContent).toBe('srv-app01 › catalina.out');
    expect(origin.title).toBe('srv-app01 › catalina.out');
  });

  it('sem catalina.out seleciona o arquivo de hoje', async () => {
    const { fixture, c } = await setup();
    c['selectServer'](1);
    http.expectOne('/api/servers/1/files').flush(files('catalina.2026-01-01.log', today));
    await fixture.whenStable();
    expect(c['file']()).toBe(today);
    expectTail(1, today).flush({ lines: [] });
  });

  it('servidor Docker mostra "Docker" na dica do campo e o rótulo Container', async () => {
    const { fixture, c, el } = await setup();
    c['servers'].set([...SERVERS, DOCKER]);
    c['serverId'].set(3);
    fixture.detectChanges();
    await fixture.whenStable();
    const title = el.querySelector<HTMLInputElement>('.server-select input')?.title;
    expect(title).toContain('Docker');
    expect(title).not.toContain('Tomcat');
    expect(el.querySelector('.file mat-label')?.textContent).toContain('Container');
    expect(el.textContent).not.toContain('Tomcat null');
    http.match(() => true);
  });

  it('servidor Tomcat continua com Arquivo e Tomcat 10.1 e o vazio pede escolher um servidor', async () => {
    const { fixture, c, el } = await setup();
    expect(el.textContent).toContain('Escolha um servidor para ver os logs');
    c['servers'].set([{ ...SERVERS[0], tomcatVersion: '10.1' }]);
    c['serverId'].set(1);
    fixture.detectChanges();
    await fixture.whenStable();
    expect(el.querySelector('.srv-meta')).toBeNull();
    expect(el.querySelector<HTMLInputElement>('.server-select input')?.title).toBe('srv-app01 · Online · Tomcat 10.1 (Alt+S)');
    expect(el.querySelector('.file mat-label')?.textContent).toContain('Arquivo');
    http.match(() => true);
  });

  it('modo últimas linhas chama tail com N e mostra as linhas', async () => {
    const { fixture, c, el } = await setup();
    c['mode'].set('tail');
    c['selectServer'](1);
    http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
    await fixture.whenStable();
    expectTail(1, 'catalina.out').flush({ lines: ['primeira'] });

    c['lineCount'].set(50);
    c['refresh']();
    const req = expectTail(1, 'catalina.out');
    expect(req.request.params.get('lines')).toBe('50');
    req.flush({ lines: ['linha um', '18-Dec-2026 10:00:00.000 SEVERE [t] erro'] });
    await fixture.whenStable();
    expect(c['lines']()).toEqual(['linha um', '18-Dec-2026 10:00:00.000 SEVERE [t] erro']);
    expect(el.textContent).toContain('linha um');
  });

  it('modo filtro envia text/regex/from/to e mostra aviso quando truncated', async () => {
    const { fixture, c, el } = await setup();
    c['selectServer'](1);
    http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
    await fixture.whenStable();
    expectTail(1, 'catalina.out').flush({ lines: [] });

    c['setMode']('filter');
    c['text'].set('NullPointer|Timeout');
    c['regex'].set(true);
    c['from'].set('2026-12-18T14:00');
    c['to'].set('2026-12-18T15:00');
    c['refresh']();
    const req = http.expectOne((r) => r.url === '/api/servers/1/files/catalina.out/search');
    expect(req.request.params.get('text')).toBe('NullPointer|Timeout');
    expect(req.request.params.get('regex')).toBe('true');
    expect(req.request.params.get('from')).toBe('2026-12-18T14:00');
    expect(req.request.params.get('to')).toBe('2026-12-18T15:00');
    req.flush({
      entries: [{ timestamp: '2026-12-18T14:05:43.998', level: 'SEVERE', text: 'erro\n\tat x.Y(Y.java:1)' }],
      truncated: true,
    });
    await fixture.whenStable();
    expect(c['lines']()).toEqual(['erro', '\tat x.Y(Y.java:1)']);
    expect(el.textContent).toContain('Resultado limitado: refine o filtro');
  });

  it('filtro com regex inválida mostra a mensagem do backend', async () => {
    const { fixture, c, el } = await setup();
    c['selectServer'](1);
    http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
    await fixture.whenStable();
    expectTail(1, 'catalina.out').flush({ lines: [] });
    c['setMode']('filter');
    c['text'].set('([');
    c['regex'].set(true);
    c['refresh']();
    http
      .expectOne((r) => r.url.endsWith('/search'))
      .flush({ error: 'BAD_REQUEST', message: 'regex inválida' }, { status: 400, statusText: 'Bad Request' });
    await fixture.whenStable();
    expect(el.textContent).toContain('Filtro inválido: regex inválida');
  });

  it('servidor OFFLINE mostra aviso e desabilita os controles', async () => {
    const { fixture, c, el } = await setup();
    c['selectServer'](2);
    await fixture.whenStable();
    expect(el.textContent).toContain('Servidor indisponível: o agente pode estar fora do ar.');
    expect(c['controlsDisabled']()).toBe(true);
    // nenhuma chamada de arquivos para servidor offline
    http.expectNone('/api/servers/2/files');
  });

  it('erro 502 mostra o mesmo aviso de servidor indisponível', async () => {
    const { fixture, c, el } = await setup();
    c['selectServer'](1);
    http
      .expectOne('/api/servers/1/files')
      .flush({ error: 'AGENT_UNAVAILABLE' }, { status: 502, statusText: 'Bad Gateway' });
    await fixture.whenStable();
    expect(el.textContent).toContain('Servidor indisponível: o agente pode estar fora do ar.');
    expect(c['controlsDisabled']()).toBe(true);
  });

  it('nenhum aviso de indisponibilidade cita o Tomcat', async () => {
    const { fixture, c, el } = await setup();
    c['selectServer'](2);
    await fixture.whenStable();
    const alerts = Array.from(el.querySelectorAll('[role="alert"]')).map((a) => a.textContent ?? '');
    expect(alerts.length).toBeGreaterThan(0);
    expect(alerts.join(' ')).not.toContain('Tomcat');
  });

  const DOCKER_ERRORS: [string, string][] = [
    ['LOG_DRIVER_UNSUPPORTED', 'O container usa um driver de log que não permite leitura (use json-file, local ou journald).'],
    ['NOT_A_MANAGER', 'O agente Docker não está em um nó manager do Swarm.'],
    ['NOT_CONFIGURED', 'O agente não está configurado (token ausente).'],
  ];
  for (const [code, msg] of DOCKER_ERRORS) {
    it(`503 ${code} na listagem e no tail mostra mensagem própria`, async () => {
      const { fixture, c, el } = await setup();
      c['servers'].set([...SERVERS, DOCKER]);
      c['selectServer'](3);
      http.expectOne('/api/servers/3/files').flush({ error: code }, { status: 503, statusText: 'Service Unavailable' });
      await fixture.whenStable();
      expect(el.textContent).toContain(msg);
      expect(el.textContent).not.toContain('Servidor ocupado');
    });

    it(`503 ${code} no tail e na busca mostra mensagem própria`, async () => {
      const { fixture, c, el } = await setup();
      c['servers'].set([...SERVERS, DOCKER]);
      c['selectServer'](3);
      http.expectOne('/api/servers/3/files').flush(files('chatbot-api'));
      await fixture.whenStable();
      expectTail(3, 'chatbot-api').flush({ error: code }, { status: 503, statusText: 'Service Unavailable' });
      await fixture.whenStable();
      expect(el.textContent).toContain(msg);
      expect(el.textContent).not.toContain('Servidor ocupado');
      c['setMode']('filter');
      c['text'].set('x');
      c['refresh']();
      http.expectOne((r) => r.url.endsWith('/search')).flush({ error: code }, { status: 503, statusText: 'Service Unavailable' });
      await fixture.whenStable();
      expect(el.textContent).toContain(msg);
    });
  }

  it('503 sem código conhecido continua "Servidor ocupado"', async () => {
    const { fixture, c, el } = await setup();
    c['selectServer'](1);
    http.expectOne('/api/servers/1/files').flush({ error: 'BUSY' }, { status: 503, statusText: 'Service Unavailable' });
    await fixture.whenStable();
    expect(el.textContent).toContain('Servidor ocupado. Tente novamente em instantes.');
  });

  it('link de download aponta para o arquivo selecionado', async () => {
    const { fixture, c, el } = await setup();
    c['selectServer'](1);
    http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
    await fixture.whenStable();
    expectTail(1, 'catalina.out').flush({ lines: [] });
    await fixture.whenStable();
    const a = el.querySelector('a[download]') as HTMLAnchorElement;
    expect(a.getAttribute('href')).toBe('/api/servers/1/files/catalina.out/download');
    expect(a.textContent?.trim()).toBe('');
  });

  describe('recarregar lista de arquivos', () => {
    async function openTail() {
      const ctx = await setup();
      ctx.c['mode'].set('tail');
      ctx.c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await ctx.fixture.whenStable();
      expectTail(1, 'catalina.out').flush({ lines: ['a'] });
      await ctx.fixture.whenStable();
      return ctx;
    }
    const reloadButton = (el: HTMLElement) =>
      el.querySelector('button[aria-label="Recarregar lista"]') as HTMLButtonElement;

    it('botão busca a lista de novo e mantém o arquivo aberto sem nova leitura', async () => {
      const { fixture, c, el } = await openTail();
      reloadButton(el).click();
      http.expectOne('/api/servers/1/files').flush(files('catalina.out', 'localhost.log'));
      await fixture.whenStable();
      expect(c['files']().map((f: { name: string }) => f.name)).toEqual(['catalina.out', 'localhost.log']);
      expect(c['file']()).toBe('catalina.out');
      expect(c['lines']()).toEqual(['a']);
    });

    it('se o arquivo aberto sumiu, abre o padrão da lista nova', async () => {
      const { fixture, c } = await openTail();
      c['reloadFiles']();
      http.expectOne('/api/servers/1/files').flush(files(today));
      await fixture.whenStable();
      expect(c['file']()).toBe(today);
      expectTail(1, today).flush({ lines: ['b'] });
    });

    it('carrega o padrão quando a lista estava vazia', async () => {
      const { fixture, c } = await setup();
      c['mode'].set('tail');
      c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush([]);
      await fixture.whenStable();
      expect(c['file']()).toBeNull();
      c['reloadFiles']();
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await fixture.whenStable();
      expect(c['file']()).toBe('catalina.out');
      expectTail(1, 'catalina.out').flush({ lines: [] });
    });

    it('não interrompe o stream ao vivo do arquivo aberto', async () => {
      const { fixture, c } = await setup();
      c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await fixture.whenStable();
      expectTail(1, 'catalina.out').flush({ lines: [] });
      await fixture.whenStable();
      const es = FakeEventSource.instances[0];
      c['reloadFiles']();
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await fixture.whenStable();
      expect(es.closed).toBe(false);
      expect(FakeEventSource.instances.length).toBe(1);
    });

    it('servidor OFFLINE deixa o botão desabilitado', async () => {
      const { fixture, c, el } = await setup();
      c['selectServer'](2);
      fixture.detectChanges();
      await fixture.whenStable();
      expect(reloadButton(el).disabled).toBe(true);
    });
  });

  describe('modo ao vivo', () => {
    async function openLive() {
      const ctx = await setup();
      ctx.c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await ctx.fixture.whenStable();
      expectTail(1, 'catalina.out').flush({ lines: ['antiga'] });
      await ctx.fixture.whenStable();
      return { ...ctx, es: FakeEventSource.instances[0] };
    }
    const lines = (es: FakeEventSource, ...l: string[]) => es.emit('lines', JSON.stringify(l));

    it('arquivo datado antigo abre em "Últimas linhas", sem stream', async () => {
      const { fixture, c } = await openLive();
      c['files'].set(files('catalina.out', 'catalina.2026-12-18.log', 'catalina.2026-12-17.log'));
      c['selectFile']('catalina.2026-12-17.log');
      await fixture.whenStable();
      expect(c['mode']()).toBe('tail');
      expect(FakeEventSource.open.length).toBe(0);
      expectTail(1, 'catalina.2026-12-17.log').flush({ lines: ['de ontem'] });
      await fixture.whenStable();
      expect(c['lines']()).toEqual(['de ontem']);
      expect(FakeEventSource.open.length).toBe(0);
    });

    it('arquivo datado mais recente continua ao vivo', async () => {
      const { fixture, c } = await openLive();
      c['files'].set(files('catalina.out', 'catalina.2026-12-18.log', 'catalina.2026-12-17.log'));
      c['selectFile']('catalina.2026-12-18.log');
      await fixture.whenStable();
      expect(c['mode']()).toBe('live');
      expectTail(1, 'catalina.2026-12-18.log').flush({ lines: [] });
      await fixture.whenStable();
      expect(FakeEventSource.open.length).toBe(1);
      expect(FakeEventSource.open[0].url).toBe('/api/servers/1/files/catalina.2026-12-18.log/stream');
    });

    it('é o modo padrão: carrega tail de 500 e depois conecta o stream', async () => {
      const { c, es } = await openLive();
      expect(c['mode']()).toBe('live');
      expect(c['lines']()).toEqual(['antiga']);
      expect(es.url).toBe('/api/servers/1/files/catalina.out/stream');
      expect(FakeEventSource.open.length).toBe(1);
    });

    it('anexa linhas recebidas', async () => {
      const { fixture, c, es } = await openLive();
      lines(es, 'a', 'b');
      await fixture.whenStable();
      expect(c['lines']()).toEqual(['antiga', 'a', 'b']);
    });

    it('buffer limita a 20000 linhas descartando as mais antigas', async () => {
      const { fixture, c, es } = await openLive();
      const big = Array.from({ length: MAX_LIVE_LINES }, (_, i) => `l${i}`);
      lines(es, ...big);
      lines(es, 'ultima');
      await fixture.whenStable();
      const all = c['lines']() as string[];
      expect(all.length).toBe(MAX_LIVE_LINES);
      expect(all[0]).toBe('l1');
      expect(all[all.length - 1]).toBe('ultima');
    });

    it('pausa acumula sem exibir e retomar exibe tudo', async () => {
      const { fixture, c, es, el } = await openLive();
      const pauseBtn = el.querySelector('.pause') as HTMLButtonElement;
      expect(pauseBtn.title).toBe('Pausar');
      expect(pauseBtn.textContent?.trim()).toBe('');
      c['togglePause']();
      lines(es, 'x', 'y');
      await fixture.whenStable();
      expect(c['lines']()).toEqual(['antiga']);
      expect(c['pending']()).toEqual(['x', 'y']);
      expect(pauseBtn.title).toBe('Continuar');
      expect(pauseBtn.getAttribute('aria-label')).toBe('Continuar');
      expect(pauseBtn.textContent?.trim()).toBe('2');
      c['togglePause']();
      await fixture.whenStable();
      expect(c['lines']()).toEqual(['antiga', 'x', 'y']);
      expect(c['pending']()).toEqual([]);
      expect(pauseBtn.title).toBe('Pausar');
      expect(pauseBtn.textContent?.trim()).toBe('');
    });

    it('reset insere a linha "— arquivo reiniciado —"', async () => {
      const { fixture, c, es } = await openLive();
      es.emit('reset', '{}');
      await fixture.whenStable();
      expect(c['lines']().at(-1)).toBe('— arquivo reiniciado —');
    });

    it('rotated troca o arquivo, busca o tail do novo e reconecta', async () => {
      const { fixture, c, es } = await openLive();
      es.emit('rotated', JSON.stringify({ file: 'catalina.2026-12-19.log' }));
      await fixture.whenStable();
      expect(c['file']()).toBe('catalina.2026-12-19.log');
      expect(c['files']().some((f: { name: string }) => f.name === 'catalina.2026-12-19.log')).toBe(true);
      expect(c['lines']().at(-1)).toBe('— novo arquivo: catalina.2026-12-19.log —');
      expect(es.closed).toBe(true);
      expect(FakeEventSource.open.length).toBe(0);
      expectTail(1, 'catalina.2026-12-19.log').flush({ lines: ['ja escrita'] });
      await fixture.whenStable();
      expect(c['lines']().slice(-2)).toEqual(['— novo arquivo: catalina.2026-12-19.log —', 'ja escrita']);
      expect(FakeEventSource.open.length).toBe(1);
      expect(FakeEventSource.open[0].url).toBe('/api/servers/1/files/catalina.2026-12-19.log/stream');
    });

    it('down mostra "Conexão perdida" com botão Reconectar que busca o tail e reconecta', async () => {
      const { fixture, c, es, el } = await openLive();
      es.onerror?.();
      await fixture.whenStable();
      expect(el.textContent).toContain('Conexão perdida');
      expect(el.textContent).toContain('Servidor indisponível: o agente pode estar fora do ar.');
      const btn = Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('Reconectar'))!;
      btn.click();
      expectTail(1, 'catalina.out').flush({ lines: ['nova'] });
      await fixture.whenStable();
      expect(c['connectionLost']()).toBe(false);
      expect(FakeEventSource.open.length).toBe(1);
      expect(FakeEventSource.instances.length).toBe(2);
      expect(c['lines']()).toEqual(['nova']);
    });

    for (const [code, msg] of [
      ['TOO_MANY_STREAMS', 'Limite de conexões ao vivo deste servidor atingido. Feche outras abas ao vivo ou tente mais tarde.'],
      ['BUSY', 'Painel sobrecarregado no momento. Tente novamente em instantes.'],
      ['AGENT_UNAVAILABLE', 'Conexão perdida. Servidor indisponível: o agente pode estar fora do ar.'],
      ['LOG_DRIVER_UNSUPPORTED', 'O container usa um driver de log que não permite leitura (use json-file, local ou journald).'],
      ['NOT_A_MANAGER', 'O agente Docker não está em um nó manager do Swarm.'],
      ['NOT_CONFIGURED', 'O agente não está configurado (token ausente).'],
    ]) {
      it(`erro ${code} do stream mostra mensagem própria com Reconectar, sem reconectar sozinho`, async () => {
        const { fixture, c, es, el } = await openLive();
        es.serverError(JSON.stringify({ error: code }));
        await fixture.whenStable();
        expect(el.textContent).toContain(msg);
        if (code !== 'AGENT_UNAVAILABLE') expect(el.textContent).not.toContain('o agente pode estar fora do ar');
        expect(es.closed).toBe(true);
        expect(FakeEventSource.instances.length).toBe(1);
        const btn = Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('Reconectar'))!;
        expect(btn).toBeTruthy();
        btn.click();
        expectTail(1, 'catalina.out').flush({ lines: ['nova'] });
        await fixture.whenStable();
        expect(el.textContent).not.toContain(msg);
        expect(FakeEventSource.open.length).toBe(1);
        expect(c['lines']()).toEqual(['nova']);
      });
    }

    it('texto no modo ao vivo filtra só na tela, sem reconectar', async () => {
      const { fixture, c, es } = await openLive();
      lines(es, 'erro grave', 'tudo bem', 'outro ERRO');
      c['text'].set('erro');
      await fixture.whenStable();
      expect(c['visibleLines']()).toEqual(['erro grave', 'outro ERRO']);
      expect(c['lines']().length).toBe(4);
      expect(FakeEventSource.instances.length).toBe(1);
      c['regex'].set(true);
      c['text'].set('(');
      expect(c['visibleLines']().length).toBe(4);
    });

    it('trocar arquivo ou modo fecha o stream anterior', async () => {
      const { fixture, c, es } = await openLive();
      c['selectFile']('catalina.out');
      expect(es.closed).toBe(true);
      expectTail(1, 'catalina.out').flush({ lines: [] });
      await fixture.whenStable();
      expect(FakeEventSource.open.length).toBe(1);
      c['setMode']('tail');
      expect(FakeEventSource.open.length).toBe(0);
      expectTail(1, 'catalina.out').flush({ lines: [] });
    });

    it('trocar de servidor ou destruir o componente fecha o stream', async () => {
      const { fixture, c } = await openLive();
      c['selectServer'](2);
      expect(FakeEventSource.open.length).toBe(0);
      c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await fixture.whenStable();
      expectTail(1, 'catalina.out').flush({ lines: [] });
      expect(FakeEventSource.open.length).toBe(1);
      fixture.destroy();
      expect(FakeEventSource.open.length).toBe(0);
    });

    it('"Ir para o fim" aparece quando o usuário rola para cima e religa a rolagem', async () => {
      const { fixture, c, el } = await openLive();
      c['autoScroll'].set(false);
      await fixture.whenStable();
      const btn = Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('Ir para o fim'))!;
      btn.click();
      await fixture.whenStable();
      expect(c['autoScroll']()).toBe(true);
    });

    it('trocar para filtro com o tail ao vivo em andamento não abre stream', async () => {
      const ctx = await setup();
      ctx.c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await ctx.fixture.whenStable();
      const req = expectTail(1, 'catalina.out');
      ctx.c['setMode']('filter');
      expect(req.cancelled).toBe(true);
      await ctx.fixture.whenStable();
      expect(FakeEventSource.instances.length).toBe(0);
      expect(ctx.c['lines']()).toEqual([]);
    });

    it('pausado, lines + pending nunca passa de 20000', async () => {
      const { fixture, c, es } = await openLive();
      lines(es, ...Array.from({ length: MAX_LIVE_LINES - 1 }, (_, i) => `l${i}`));
      c['togglePause']();
      lines(es, ...Array.from({ length: 30000 }, (_, i) => `p${i}`));
      lines(es, 'fim');
      await fixture.whenStable();
      expect(c['lines']().length + c['pending']().length).toBeLessThanOrEqual(MAX_LIVE_LINES);
      expect(c['pending']().at(-1)).toBe('fim');
      c['togglePause']();
      expect(c['lines']().length).toBe(MAX_LIVE_LINES);
      expect(c['lines']().at(-1)).toBe('fim');
    });
  });

  describe('ações do grupo', () => {
    const only = (...actions: ServerAction[]): ServerSummary[] => [{ ...SERVERS[0], actions }, SERVERS[1]];
    const modes = async (fixture: { whenStable(): Promise<unknown> }, el: HTMLElement) => {
      (el.querySelector('.modes .mat-mdc-select-trigger') as HTMLElement).click();
      await fixture.whenStable();
      return Array.from(document.querySelectorAll('mat-option')).map((o) => o.textContent?.trim());
    };

    async function setupWith(list: ServerSummary[]) {
      FakeEventSource.instances = [];
      TestBed.configureTestingModule({
        imports: [ViewerComponent],
        providers: [
          provideZonelessChangeDetection(),
          provideHttpClient(),
          provideHttpClientTesting(),
          { provide: EVENT_SOURCE_FACTORY, useValue: (url: string) => new FakeEventSource(url) },
        ],
      });
      http = TestBed.inject(HttpTestingController);
      const fixture = TestBed.createComponent(ViewerComponent);
      fixture.detectChanges();
      http.expectOne('/api/servers').flush(list);
      await fixture.whenStable();
      return { fixture, c: fixture.componentInstance as Viewer, el: fixture.nativeElement as HTMLElement };
    }

    it('sem STREAM abre em Últimas linhas e esconde Ao vivo', async () => {
      const { fixture, c, el } = await setupWith(only('VIEW'));
      c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await fixture.whenStable();
      expectTail(1, 'catalina.out').flush({ lines: ['a'] });
      await fixture.whenStable();
      expect(c['mode']()).toBe('tail');
      expect(FakeEventSource.instances.length).toBe(0);
      expect(await modes(fixture, el)).toEqual(['Últimas linhas']);
      expect(el.querySelector('a[download]')).toBeNull();
    });

    it('sem SEARCH esconde Filtro', async () => {
      const { fixture, c, el } = await setupWith(only('VIEW', 'STREAM', 'DOWNLOAD'));
      c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await fixture.whenStable();
      expectTail(1, 'catalina.out').flush({ lines: [] });
      await fixture.whenStable();
      expect(await modes(fixture, el)).toEqual(['Ao vivo', 'Últimas linhas']);
    });

    it('com todas as ações mostra tudo', async () => {
      const { fixture, c, el } = await setupWith(SERVERS);
      c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await fixture.whenStable();
      expectTail(1, 'catalina.out').flush({ lines: [] });
      await fixture.whenStable();
      expect(await modes(fixture, el)).toEqual(['Ao vivo', 'Últimas linhas', 'Filtro']);
      expect(el.querySelector('a[download]')).not.toBeNull();
    });

    it('lista vazia mostra estado sem acesso', async () => {
      const { el } = await setupWith([]);
      expect(el.textContent).toContain('Você ainda não tem acesso a nenhum servidor.');
      expect(el.textContent).toContain('Peça ao administrador para incluí-lo em um grupo.');
    });

    it('LEITOR com lista vazia vê "Nenhum servidor disponível." no select e o estado sem acesso', async () => {
      const { fixture, el } = await setupWith([]);
      (el.querySelector('.server-select input') as HTMLElement).click();
      await fixture.whenStable();
      expect(document.querySelector('.server-empty')?.textContent).toContain('Nenhum servidor disponível.');
      expect(document.querySelector('.server-empty')?.textContent).not.toContain('Nenhum servidor cadastrado.');
      expect(el.textContent).toContain('Você ainda não tem acesso a nenhum servidor.');
    });

    it('ADMIN com lista vazia vê "Nenhum servidor cadastrado." no select e não o estado sem acesso', async () => {
      FakeEventSource.instances = [];
      TestBed.configureTestingModule({
        imports: [ViewerComponent],
        providers: [provideZonelessChangeDetection(), provideHttpClient(), provideHttpClientTesting()],
      });
      TestBed.inject(AuthService).user.set({ username: 'admin', role: 'ADMIN', profiles: [], mustChangePassword: false, tutorialSeen: true });
      http = TestBed.inject(HttpTestingController);
      const fixture = TestBed.createComponent(ViewerComponent);
      fixture.detectChanges();
      http.expectOne('/api/servers').flush([]);
      await fixture.whenStable();
      const el = fixture.nativeElement as HTMLElement;
      (el.querySelector('.server-select input') as HTMLElement).click();
      await fixture.whenStable();
      expect(document.querySelector('.server-empty')?.textContent).toContain('Nenhum servidor cadastrado.');
      expect(el.textContent).not.toContain('Você ainda não tem acesso');
      expect(el.textContent).toContain('Escolha um servidor');
    });

    it('404 ao listar arquivos mostra a mensagem e recarrega os servidores', async () => {
      const { fixture, c, el } = await setupWith(SERVERS);
      c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush({ error: 'NOT_FOUND' }, { status: 404, statusText: 'Not Found' });
      await fixture.whenStable();
      expect(el.textContent).toContain('Arquivo não encontrado');
      http.expectOne('/api/servers').flush([SERVERS[1]]);
      await fixture.whenStable();
      expect(c['servers']().map((s: ServerSummary) => s.id)).toEqual([SERVERS[1].id]);
    });

    it('não mostra estado sem acesso enquanto carrega', () => {
      FakeEventSource.instances = [];
      TestBed.configureTestingModule({
        imports: [ViewerComponent],
        providers: [provideZonelessChangeDetection(), provideHttpClient(), provideHttpClientTesting()],
      });
      http = TestBed.inject(HttpTestingController);
      const fixture = TestBed.createComponent(ViewerComponent);
      fixture.detectChanges();
      expect((fixture.nativeElement as HTMLElement).textContent).not.toContain('Você ainda não tem acesso');
      http.expectOne('/api/servers').flush([]);
    });

    it('403 FORBIDDEN_ACTION mostra mensagem e recarrega servidores', async () => {
      const { fixture, c, el } = await setupWith(SERVERS);
      c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await fixture.whenStable();
      expectTail(1, 'catalina.out').flush({ lines: [] });
      await fixture.whenStable();
      c['setMode']('filter');
      c['refresh']();
      http
        .expectOne((r) => r.url.endsWith('/search'))
        .flush({ error: 'FORBIDDEN_ACTION' }, { status: 403, statusText: 'Forbidden' });
      await fixture.whenStable();
      expect(el.textContent).toContain('Você não tem mais permissão para esta ação.');
      http.expectOne('/api/servers').flush(SERVERS);
    });

    it('evento FORBIDDEN_ACTION do stream mostra mensagem e recarrega servidores', async () => {
      const { fixture, c, el } = await setupWith(SERVERS);
      c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await fixture.whenStable();
      expectTail(1, 'catalina.out').flush({ lines: [] });
      await fixture.whenStable();
      FakeEventSource.instances[0].serverError(JSON.stringify({ error: 'FORBIDDEN_ACTION' }));
      await fixture.whenStable();
      expect(el.textContent).toContain('Você não tem mais permissão para esta ação.');
      http.expectOne('/api/servers').flush(SERVERS);
    });

    it('403 de busca com SEARCH retirado cai em tail e mantém o aviso', async () => {
      const { fixture, c, el } = await setupWith(SERVERS);
      c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await fixture.whenStable();
      expectTail(1, 'catalina.out').flush({ lines: [] });
      await fixture.whenStable();
      c['setMode']('filter');
      c['refresh']();
      http
        .expectOne((r) => r.url.endsWith('/search'))
        .flush({ error: 'FORBIDDEN_ACTION' }, { status: 403, statusText: 'Forbidden' });
      http.expectOne('/api/servers').flush(only('VIEW', 'STREAM', 'DOWNLOAD'));
      await fixture.whenStable();
      expect(c['mode']()).toBe('tail');
      expectTail(1, 'catalina.out').flush({ lines: ['x'] });
      await fixture.whenStable();
      expect(el.textContent).toContain('Você não tem mais permissão para esta ação.');
    });

    it('evento FORBIDDEN_ACTION com STREAM retirado fecha o stream e mantém o aviso', async () => {
      const { fixture, c, el } = await setupWith(SERVERS);
      c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await fixture.whenStable();
      expectTail(1, 'catalina.out').flush({ lines: [] });
      await fixture.whenStable();
      FakeEventSource.instances[0].serverError(JSON.stringify({ error: 'FORBIDDEN_ACTION' }));
      http.expectOne('/api/servers').flush(only('VIEW', 'SEARCH', 'DOWNLOAD'));
      await fixture.whenStable();
      expectTail(1, 'catalina.out').flush({ lines: [] });
      await fixture.whenStable();
      expect(c['mode']()).toBe('tail');
      expect(FakeEventSource.instances.length).toBe(1);
      expect(FakeEventSource.open.length).toBe(0);
      expect(el.textContent).toContain('Você não tem mais permissão para esta ação.');
    });
  });

  describe('filtro rápido por severidade e navegação entre ocorrências', () => {
    const SAMPLE = [
      '2026-12-18 10:00:00 INFO servidor iniciado',
      '2026-12-18 10:00:01 WARN pool quase cheio',
      '2026-12-18 10:00:02 ERROR falha ao gravar',
      'java.lang.IllegalStateException: banco',
      '\tat br.isgh.Repo.save(Repo.java:42)',
      '2026-12-18 10:00:03 INFO requisicao ok',
      '2026-12-18 10:00:04 WARN tempo limite alto',
      '2026-12-18 10:00:05 SEVERE erro critico no banco',
    ];

    async function openWith(initialLines: string[], mode: 'live' | 'tail' = 'live') {
      const ctx = await setup();
      if (mode === 'tail') ctx.c['mode'].set('tail');
      ctx.c['selectServer'](1);
      http.expectOne('/api/servers/1/files').flush(files('catalina.out'));
      await ctx.fixture.whenStable();
      expectTail(1, 'catalina.out').flush({ lines: initialLines });
      await ctx.fixture.whenStable();
      const chip = (lvl: 'ERROR' | 'WARN' | 'INFO') =>
        ctx.el.querySelector(`.sev-chip[data-level="${lvl}"]`) as HTMLButtonElement;
      const nextBtn = () => ctx.el.querySelector('button[aria-label="Próxima ocorrência"]') as HTMLButtonElement;
      const prevBtn = () => ctx.el.querySelector('button[aria-label="Ocorrência anterior"]') as HTMLButtonElement;
      const occInput = () => ctx.el.querySelector('.occ-input') as HTMLInputElement | null;
      const occText = () =>
        (ctx.el.querySelector('.occ-total') ?? ctx.el.querySelector('.occ-count'))?.textContent?.trim();
      const typeOcc = async (value: string, submit: 'enter' | 'blur' = 'enter') => {
        const input = occInput()!;
        input.value = value;
        input.dispatchEvent(new Event('input'));
        if (submit === 'enter') {
          input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
        } else {
          input.dispatchEvent(new FocusEvent('blur'));
        }
        await ctx.fixture.whenStable();
      };
      const press = async (key: string, init: KeyboardEventInit = {}) => {
        const ev = new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true, ...init });
        document.dispatchEvent(ev);
        await ctx.fixture.whenStable();
        return ev;
      };
      return { ...ctx, chip, nextBtn, prevBtn, occInput, occText, typeOcc, press };
    }

    it('colore as linhas por padrão; um clique na severidade filtra e outro limpa', async () => {
      const lines = [...SAMPLE, '2026-12-18 10:00:06 DEBUG detalhe'];
      const { fixture, c, el, chip } = await openWith(lines);
      const count = (cls: string) => el.querySelectorAll(`.line${cls}`).length;
      const click = async (button: HTMLButtonElement) => {
        button.click();
        await fixture.whenStable();
      };
      const expectCounts = () => {
        for (const lvl of ['ERROR', 'WARN', 'INFO'] as const) expect(chip(lvl).textContent).toContain('2');
      };
      await vi.waitFor(() => expect(count('')).toBe(lines.length));
      expect([count('.sev'), count('.warn'), count('.info')]).toEqual([2, 2, 2]);
      expectCounts();
      expect(el.querySelector('.sev-clear')).toBeNull();

      // o stack trace acompanha o erro; as contagens dos outros níveis não zeram
      await click(chip('ERROR'));
      expect(chip('ERROR').getAttribute('aria-pressed')).toBe('true');
      expect(c['visibleLines']()).toEqual([...SAMPLE.slice(2, 5), SAMPLE[7]]);
      expectCounts();

      // seleção múltipla
      await click(chip('WARN'));
      expect(c['visibleLines']()).toEqual([...SAMPLE.slice(1, 5), ...SAMPLE.slice(6)]);

      await click(chip('ERROR'));
      expect(c['visibleLines']()).toEqual([SAMPLE[1], SAMPLE[6]]);
      await click(chip('WARN'));
      expect(c['visibleLines']()).toEqual(lines);

      await click(chip('INFO'));
      await click(el.querySelector('.sev-clear') as HTMLButtonElement);
      expect(c['visibleLines']()).toEqual(lines);
      expect(el.querySelector('.sev-clear')).toBeNull();
    });

    it('filtro por severidade combina com o texto ao vivo', async () => {
      const { fixture, c, chip } = await openWith(SAMPLE);
      c['text'].set('banco');
      chip('ERROR').click();
      await fixture.whenStable();
      // a linha do stack trace pertence ao erro mesmo com o cabeçalho fora da busca
      expect(c['visibleLines']()).toEqual([SAMPLE[3], SAMPLE[7]]);
      chip('ERROR').click();
      chip('INFO').click();
      await fixture.whenStable();
      expect(c['visibleLines']()).toEqual([]);
    });

    it('contadores por severidade e navegação entre ocorrências ficam na faixa superior', async () => {
      const { fixture, el, chip } = await openWith(SAMPLE);
      chip('ERROR').click();
      await fixture.whenStable();
      for (const lvl of ['ERROR', 'WARN', 'INFO'] as const) {
        expect(chip(lvl).closest('.log-bar')).not.toBeNull();
      }
      expect(el.querySelector('.occ-nav')!.closest('.log-bar')).not.toBeNull();
      expect(el.querySelector('footer.status .sev-chip')).toBeNull();
    });

    it('F3 e Shift+F3 navegam ciclicamente entre os erros selecionados e desligam autoScroll ao vivo', async () => {
      const { fixture, c, chip, occInput, occText, press } = await openWith(SAMPLE);
      chip('ERROR').click();
      await fixture.whenStable();
      expect(occInput()?.value).toBe('');
      expect(occText()).toBe('/ 2 erros');
      expect(c['activeLineIndex']()).toBeNull();
      expect(c['autoScroll']()).toBe(true);

      const ev1 = await press('F3');
      expect(ev1.defaultPrevented).toBe(true);
      expect(c['activeLineIndex']()).toBe(0);
      expect(occInput()?.value).toBe('1');
      expect(c['autoScroll']()).toBe(false);

      await press('F3');
      expect(c['activeLineIndex']()).toBe(3);
      expect(occInput()?.value).toBe('2');

      // dá a volta para o primeiro
      await press('F3');
      expect(c['activeLineIndex']()).toBe(0);
      expect(occInput()?.value).toBe('1');

      // Shift+F3 volta para o último
      const evPrev = await press('F3', { shiftKey: true });
      expect(evPrev.defaultPrevented).toBe(true);
      expect(c['activeLineIndex']()).toBe(3);
      expect(occInput()?.value).toBe('2');
    });

    it('F3 e Shift+F3 não fazem nada sem texto nem severidade selecionada', async () => {
      const { c, press } = await openWith(SAMPLE);
      for (const shiftKey of [false, true]) {
        const ev = await press('F3', { shiftKey });
        // continua sem abrir a busca do navegador
        expect(ev.defaultPrevented).toBe(true);
        expect(c['activeLineIndex']()).toBeNull();
        expect(c['autoScroll']()).toBe(true);
      }
    });

    it('Shift+F3 sem posição inicial vai direto ao último erro', async () => {
      const { fixture, c, chip, press } = await openWith(SAMPLE, 'tail');
      chip('ERROR').click();
      await fixture.whenStable();
      await press('F3', { shiftKey: true });
      expect(c['activeLineIndex']()).toBe(3);
    });

    it('com WARN selecionado navega entre avisos', async () => {
      const { fixture, c, chip, nextBtn, occInput, occText } = await openWith(SAMPLE, 'tail');
      chip('WARN').click();
      await fixture.whenStable();
      expect(occText()).toBe('/ 2 avisos');

      nextBtn().click();
      await fixture.whenStable();
      expect(c['activeLineIndex']()).toBe(0);
      expect(occInput()?.value).toBe('1');

      nextBtn().click();
      await fixture.whenStable();
      expect(c['activeLineIndex']()).toBe(1);
      expect(occInput()?.value).toBe('2');
    });

    it('permite informar o número da ocorrência desejada entre as severidades selecionadas', async () => {
      const { fixture, c, chip, occInput, occText, typeOcc, press } = await openWith(SAMPLE, 'tail');
      chip('ERROR').click();
      chip('WARN').click();
      await fixture.whenStable();
      // WARN e ERROR/SEVERE na lista filtrada (com o stack trace): índices 0, 1, 4 e 5
      expect(occText()).toBe('/ 4 ocorrências');

      await typeOcc('3', 'enter');
      expect(c['activeLineIndex']()).toBe(4);
      expect(occInput()?.value).toBe('3');

      // F3 continua a partir da ocorrência digitada
      await press('F3');
      expect(c['activeLineIndex']()).toBe(5);
      expect(occInput()?.value).toBe('4');

      // valor acima do máximo é limitado ao último registro
      await typeOcc('99', 'blur');
      expect(c['activeLineIndex']()).toBe(5);
      expect(occInput()?.value).toBe('4');

      // valor 0 é limitado ao primeiro registro
      await typeOcc('0', 'enter');
      expect(c['activeLineIndex']()).toBe(0);
      expect(occInput()?.value).toBe('1');

      // entrada inválida restaura o valor atual sem mover a seleção
      await typeOcc('abc', 'enter');
      expect(c['activeLineIndex']()).toBe(0);
      expect(occInput()?.value).toBe('1');
    });

    it('Esc no campo de número da ocorrência cancela edição sem restaurar o log maximizado', async () => {
      const { fixture, c, chip, occInput } = await openWith(SAMPLE, 'tail');
      chip('ERROR').click();
      c['setLogExpanded'](true);
      await fixture.whenStable();
      const input = occInput()!;
      input.value = '2';
      input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
      await fixture.whenStable();
      expect(input.value).toBe('');
      expect(c['logExpanded']()).toBe(true);
    });

    it('com termo de busca navega entre os matches e desabilita botões quando há 0 ocorrências', async () => {
      const { fixture, c, nextBtn, prevBtn, occInput, occText, press } = await openWith(SAMPLE);
      c['text'].set('banco');
      await fixture.whenStable();
      expect(occText()).toBe('/ 2 ocorrências');
      expect(c['activeLineIndex']()).toBeNull();

      await press('F3');
      expect(c['activeLineIndex']()).toBe(0);
      expect(occInput()?.value).toBe('1');

      await press('F3');
      expect(c['activeLineIndex']()).toBe(1);
      expect(occInput()?.value).toBe('2');

      // regex inválida não navega e desabilita botões
      c['regex'].set(true);
      c['text'].set('(');
      await fixture.whenStable();
      expect(occInput()).toBeNull();
      expect(occText()).toBe('0 ocorrências');
      expect(nextBtn().disabled).toBe(true);
      expect(prevBtn().disabled).toBe(true);
    });

    it('só mostra a navegação de ocorrências com texto ou severidade ativos', async () => {
      const { fixture, c, el, chip } = await openWith(SAMPLE);
      const nav = () => el.querySelector('.occ-nav');
      expect(nav()).toBeNull();

      chip('ERROR').click();
      await fixture.whenStable();
      expect(nav()).not.toBeNull();

      chip('ERROR').click();
      await fixture.whenStable();
      expect(nav()).toBeNull();

      c['text'].set('banco');
      await fixture.whenStable();
      expect(nav()).not.toBeNull();

      c['text'].set('');
      await fixture.whenStable();
      expect(nav()).toBeNull();
    });

    it('F3 fica bloqueado enquanto o modal de atalhos está aberto', async () => {
      const { fixture, c, chip, press } = await openWith(SAMPLE, 'tail');
      chip('ERROR').click();
      await fixture.whenStable();
      await press('F1');
      await press('F3');
      expect(c['activeLineIndex']()).toBeNull();
    });
  });
});
