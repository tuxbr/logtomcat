import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { AuditPage } from '../core/models';
import { AuditComponent } from './audit.component';

type C = AuditComponent & Record<string, any>;

const page = (n: number, total = 120): AuditPage => ({
  content: [
    { at: '2026-12-18T14:05:43Z', username: 'ana', serverName: 'srv-app01', file: 'catalina.out', action: 'TAIL' },
    { at: '2026-12-18T14:00:00Z', username: 'ana', serverName: 'srv-app01', file: null, action: 'LIST' },
  ],
  totalElements: total,
  page: n,
  size: 50,
});

describe('AuditComponent', () => {
  let http: HttpTestingController;
  const expectAudit = (): TestRequest => http.expectOne((r) => r.url === '/api/audit');

  async function setup() {
    TestBed.configureTestingModule({
      imports: [AuditComponent],
      providers: [provideZonelessChangeDetection(), provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(AuditComponent);
    fixture.detectChanges();
    http.expectOne('/api/servers').flush([
      { id: 1, name: 'srv-app01', baseUrl: 'http://a', status: 'ONLINE', actions: ['VIEW'] },
      { id: 2, name: 'srv-app02', baseUrl: 'http://b', status: 'ONLINE', actions: ['VIEW'] },
    ]);
    const first = expectAudit();
    expect(first.request.params.get('page')).toBe('0');
    expect(first.request.params.get('size')).toBe('50');
    first.flush(page(0));
    await fixture.whenStable();
    return { fixture, c: fixture.componentInstance as C, el: fixture.nativeElement as HTMLElement };
  }

  afterEach(() => http.verify());

  it('mostra os eventos com ação traduzida', async () => {
    const { el } = await setup();
    expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(2);
    expect(el.textContent).toContain('Últimas linhas');
    expect(el.textContent).toContain('Listagem');
    expect(el.textContent).toContain('srv-app01');
  });

  it('mostra o paginador em português', async () => {
    const { el } = await setup();
    const text = el.querySelector('mat-paginator')!.textContent!;
    expect(text).toContain('Itens por página');
    expect(text).toContain('1 – 50 de 120');
    expect(text).not.toContain('Items per page');
    const next = el.querySelector('button.mat-mdc-paginator-navigation-next')!;
    expect(next.getAttribute('aria-label')).toBe('Próxima página');
  });

  it('filtra por usuário e servidor e pagina', async () => {
    const { fixture, c } = await setup();
    c['username'].set('ana');
    c['serverId'].set(2);
    c['applyFilter']();
    let req = expectAudit();
    expect(req.request.params.get('username')).toBe('ana');
    expect(req.request.params.get('serverId')).toBe('2');
    expect(req.request.params.get('page')).toBe('0');
    req.flush(page(0));
    await fixture.whenStable();

    c['onPage']({ pageIndex: 1, pageSize: 50, length: 120 });
    req = expectAudit();
    expect(req.request.params.get('page')).toBe('1');
    expect(req.request.params.get('username')).toBe('ana');
    req.flush(page(1));
    await fixture.whenStable();
    expect(c['page']()).toBe(1);
    expect(c['total']()).toBe(120);
  });

  it('limpar filtro remove usuário e servidor', async () => {
    const { c } = await setup();
    c['username'].set('ana');
    c['serverId'].set(1);
    c['clearFilter']();
    const req = expectAudit();
    expect(req.request.params.has('username')).toBe(false);
    expect(req.request.params.has('serverId')).toBe(false);
    req.flush(page(0));
  });

  describe('aba Administração', () => {
    const adminPage = {
      content: [
        { at: '2026-12-18T14:05:43Z', actor: 'admin', action: 'GROUP_ACTION_ADDED', targetType: 'GROUP', targetName: 'Suporte', details: 'SEARCH' },
        { at: '2026-12-18T14:00:00Z', actor: 'admin', action: 'GROUP_RENAMED', targetType: 'GROUP', targetName: 'Novo', details: 'Velho → Novo' },
        { at: '2026-12-18T13:00:00Z', actor: 'bia', action: 'OUTRA', targetType: 'GROUP', targetName: 'X', details: null },
      ],
      totalElements: 3,
      page: 0,
      size: 50,
    };
    const expectAdmin = (): TestRequest => http.expectOne((r) => r.url === '/api/audit/admin');

    async function openTab(fixture: any, el: HTMLElement) {
      http.expectNone((r) => r.url === '/api/audit/admin');
      (el.querySelectorAll('.mdc-tab')[1] as HTMLElement).click();
      fixture.detectChanges();
      await fixture.whenStable();
    }

    it('aba Administração carrega e traduz ações', async () => {
      const { fixture, el } = await setup();
      await openTab(fixture, el);
      const req = expectAdmin();
      expect(req.request.params.get('page')).toBe('0');
      expect(req.request.params.get('size')).toBe('50');
      req.flush(adminPage);
      await fixture.whenStable();
      fixture.detectChanges();
      const text = el.textContent!;
      expect(text).toContain('Ação concedida');
      expect(text).toContain('Buscar');
      expect(text).toContain('Grupo renomeado');
      expect(text).toContain('Velho → Novo');
      expect(text).toContain('OUTRA');
    });

    it('traduz ações de perfil e acesso direto', async () => {
      const { fixture, el } = await setup();
      await openTab(fixture, el);
      const codes: Record<string, string> = {
        PROFILE_CREATED: 'Perfil criado',
        PROFILE_DELETED: 'Perfil excluído',
        PROFILE_RENAMED: 'Perfil renomeado',
        USER_PROFILE_ADDED: 'Perfil concedido',
        USER_PROFILE_REMOVED: 'Perfil retirado',
        GROUP_PROFILE_ADDED: 'Perfil incluído',
        GROUP_PROFILE_REMOVED: 'Perfil retirado do grupo',
        SERVER_GRANT_ADDED: 'Acesso direto concedido',
        SERVER_GRANT_REMOVED: 'Acesso direto retirado',
        SERVER_GRANT_CHANGED: 'Acesso direto alterado',
      };
      expectAdmin().flush({
        content: Object.keys(codes).map((action, i) => ({
          at: '2026-12-18T14:05:43Z', actor: 'admin', action, targetType: 'PROFILE', targetName: `alvo${i}`, details: null,
        })),
        totalElements: 10, page: 0, size: 50,
      });
      await fixture.whenStable();
      fixture.detectChanges();
      const cells = Array.from(el.querySelectorAll('tr.mat-mdc-row')).map((r) => r.querySelectorAll('td')[2].textContent!.trim());
      expect(cells).toEqual(Object.values(codes));
    });

    it('filtra por quem fez', async () => {
      const { fixture, c, el } = await setup();
      await openTab(fixture, el);
      expectAdmin().flush(adminPage);
      await fixture.whenStable();
      c['actor'].set('bia');
      c['applyAdminFilter']();
      const req = expectAdmin();
      expect(req.request.params.get('actor')).toBe('bia');
      expect(req.request.params.get('page')).toBe('0');
      req.flush(adminPage);
    });
  });
});
