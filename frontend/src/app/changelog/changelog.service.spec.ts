import { TestBed } from '@angular/core/testing';
import { ApplicationRef, provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { OverlayContainer } from '@angular/cdk/overlay';
import { MatDialog } from '@angular/material/dialog';
import { ChangelogRelease } from '../core/models';
import { APP_VERSION } from '../core/version';
import { ChangelogService } from './changelog.service';

const RELEASES: ChangelogRelease[] = [
  {
    id: 7,
    version: null,
    date: '2026-12-25',
    pending: true,
    items: [
      { type: 'NOVO', text: 'Teclas de atalho' },
      { type: 'CORRECAO', text: 'Foco dos combos' },
    ],
  },
  { id: 6, version: null, date: '2026-12-24', pending: true, items: [{ type: 'MELHORIA', text: 'Novo layout' }] },
  { id: 5, version: null, date: '2026-12-20', pending: false, items: [{ type: 'NOVO', text: 'Coisa antiga' }] },
];

describe('ChangelogService', () => {
  let service: ChangelogService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideZonelessChangeDetection(), provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(ChangelogService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(async () => {
    TestBed.inject(MatDialog).closeAll();
    await stable();
    http.match(() => true);
    TestBed.inject(OverlayContainer).ngOnDestroy();
  });

  const stable = () => TestBed.inject(ApplicationRef).whenStable();
  const modal = () => document.querySelector('mat-dialog-container') as HTMLElement | null;
  const checkbox = () => modal()?.querySelector('input[type="checkbox"]') as HTMLInputElement | null;
  const fechar = () =>
    Array.from(modal()!.querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Fechar') as HTMLButtonElement;

  /** O modal só some do DOM depois da animação; espera isso acontecer. */
  const closed = () => vi.waitFor(() => expect(modal()).toBeNull());

  async function open(action: 'showPending' | 'showAll', releases: ChangelogRelease[] = RELEASES) {
    service[action]();
    http.expectOne('/api/changelog').flush(releases);
    await stable();
  }

  async function openWithError(action: 'showPending' | 'showAll') {
    service[action]();
    http.expectOne('/api/changelog').flush(null, { status: 500, statusText: 'Erro' });
    await stable();
  }

  it('showPending mostra só as pendentes, com data, etiquetas e a caixa desmarcada', async () => {
    await open('showPending');
    const text = modal()!.textContent!;
    expect(text).toContain('Novidades');
    expect(text).toContain('25/12/2026');
    expect(text).toContain('24/12/2026');
    expect(text).toContain('Teclas de atalho');
    expect(text).not.toContain('Coisa antiga');
    const tags = Array.from(modal()!.querySelectorAll('.change-tag')).map((t) => t.textContent?.trim());
    expect(tags).toEqual(['Novo', 'Correção', 'Melhoria']);
    expect(text).toContain('Não exibir novamente até haver novidades');
    expect(checkbox()!.checked).toBe(false);
  });

  it('showPending sem pendentes não abre o modal', async () => {
    await open('showPending', [RELEASES[2]]);
    expect(modal()).toBeNull();
  });

  it('showPending com erro não abre o modal', async () => {
    await openWithError('showPending');
    expect(modal()).toBeNull();
  });

  it('fechar com a caixa marcada dispensa até a mais recente exibida', async () => {
    await open('showPending');
    checkbox()!.click();
    await stable();
    fechar().click();
    await closed();
    const req = http.expectOne('/api/changelog/dismissed');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({ id: 7 });
  });

  it('Esc com a caixa marcada também dispensa', async () => {
    await open('showPending');
    checkbox()!.click();
    await stable();
    document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', keyCode: 27, bubbles: true }));
    await closed();
    expect(http.expectOne('/api/changelog/dismissed').request.body).toEqual({ id: 7 });
  });

  it('fechar sem marcar não dispensa', async () => {
    await open('showPending');
    fechar().click();
    await closed();
    http.expectNone('/api/changelog/dismissed');
  });

  it('falha ao salvar a dispensa não gera erro', async () => {
    await open('showPending');
    checkbox()!.click();
    await stable();
    fechar().click();
    await closed();
    http.expectOne('/api/changelog/dismissed').flush(null, { status: 500, statusText: 'Erro' });
    // rxjs relança erro sem tratamento em um setTimeout; o vitest falharia aqui
    await new Promise((r) => setTimeout(r));
    expect(modal()).toBeNull();
  });

  it('showAll mostra todas, sem a caixa e sem dispensar', async () => {
    await open('showAll');
    expect(modal()!.textContent).toContain('Teclas de atalho');
    expect(modal()!.textContent).toContain('Coisa antiga');
    expect(checkbox()).toBeNull();
    fechar().click();
    await closed();
    http.expectNone('/api/changelog/dismissed');
  });

  it('mostra a versão do painel ao lado do título', async () => {
    await open('showAll');
    expect(modal()!.querySelector('h2 .version')?.textContent).toBe(`· Versão ${APP_VERSION}`);
  });

  it('agrupa por versão, mesmo com publicações no mesmo dia', async () => {
    const [a, b, old] = RELEASES;
    await open('showAll', [
      { ...a, id: 9, version: '1.0.2' },
      { ...b, id: 8, version: '1.0.1', date: a.date },
      { ...old, id: 7, version: '1.0.1', date: a.date },
      { ...old, id: 6, date: a.date },
    ]);
    const sections = Array.from(modal()!.querySelectorAll('section')).map((s) => [
      s.querySelector('h3')?.textContent?.trim(),
      s.querySelectorAll('li').length,
    ]);
    expect(sections).toEqual([
      ['Versão 1.0.2 · 25/12/2026', 2],
      ['Versão 1.0.1 · 25/12/2026', 2],
      ['25/12/2026', 1],
    ]);
  });

  it('publicações sem versão do mesmo dia ficam sob uma única data', async () => {
    await open('showAll', [{ ...RELEASES[1], id: 8, date: '2026-12-25' }, ...RELEASES]);
    const texts = (selector: string) =>
      Array.from(modal()!.querySelectorAll(selector)).map((e) => e.textContent?.trim());
    expect(texts('h3')).toEqual(['25/12/2026', '24/12/2026', '20/12/2026']);
    expect(texts('section:first-of-type li span:last-child')).toEqual([
      'Novo layout',
      'Teclas de atalho',
      'Foco dos combos',
    ]);
  });

  it('showAll sem publicações avisa', async () => {
    await open('showAll', []);
    expect(modal()!.textContent).toContain('Nenhuma novidade publicada.');
  });

  it('showAll com erro avisa', async () => {
    await openWithError('showAll');
    expect(modal()!.textContent).toContain('Não foi possível carregar as novidades.');
  });

  it('close durante a busca cancela e não abre o modal', async () => {
    service.showPending();
    const req = http.expectOne('/api/changelog');
    service.close();
    await stable();
    expect(req.cancelled).toBe(true);
    expect(modal()).toBeNull();
  });

  it('close com a caixa marcada fecha sem dispensar', async () => {
    await open('showPending');
    checkbox()!.click();
    await stable();
    service.close();
    await closed();
    http.expectNone('/api/changelog/dismissed');
  });
});
