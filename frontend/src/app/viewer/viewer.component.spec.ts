import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { ServerSummary } from '../core/models';
import { todayLogName } from './log-format';
import { ViewerComponent } from './viewer.component';

const SERVERS: ServerSummary[] = [
  { id: 1, name: 'srv-app01', baseUrl: 'http://a:8080/logagent', tomcatVersion: '10', status: 'ONLINE' },
  { id: 2, name: 'srv-app02', baseUrl: 'http://b:8080/logagent', tomcatVersion: '9', status: 'OFFLINE' },
];

/** Acesso aos membros protegidos do componente nos testes. */
type Viewer = ViewerComponent & Record<string, any>;

describe('ViewerComponent', () => {
  let http: HttpTestingController;

  async function setup() {
    TestBed.configureTestingModule({
      imports: [ViewerComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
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

  it('ao escolher servidor carrega arquivos e seleciona o de hoje', async () => {
    const { fixture, c } = await setup();
    c['selectServer'](1);
    http.expectOne('/api/servers/1/files').flush(files('catalina.out', today, 'catalina.2026-01-01.log'));
    await fixture.whenStable();
    expect(c['file']()).toBe(today);
    expectTail(1, today).flush({ lines: ['a'] });
  });

  it('sem o arquivo de hoje seleciona catalina.out', async () => {
    const { fixture, c } = await setup();
    c['selectServer'](1);
    http.expectOne('/api/servers/1/files').flush(files('catalina.2026-01-01.log', 'catalina.out'));
    await fixture.whenStable();
    expect(c['file']()).toBe('catalina.out');
    expectTail(1, 'catalina.out').flush({ lines: [] });
  });

  it('modo últimas linhas chama tail com N e mostra as linhas', async () => {
    const { fixture, c, el } = await setup();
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

    c['mode'].set('filter');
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
    c['mode'].set('filter');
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
    expect(el.textContent).toContain('Servidor indisponível: o Tomcat pode estar fora do ar.');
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
    expect(el.textContent).toContain('Servidor indisponível: o Tomcat pode estar fora do ar.');
    expect(c['controlsDisabled']()).toBe(true);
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
  });
});
