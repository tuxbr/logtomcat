import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { ServerSummary } from '../core/models';
import { ServerRailComponent } from './server-rail.component';

const srv = (id: number, name: string, extra: Partial<ServerSummary> = {}): ServerSummary => ({
  id,
  name,
  baseUrl: 'http://x',
  type: 'TOMCAT',
  tomcatVersion: '10',
  status: 'ONLINE',
  actions: ['VIEW'],
  ...extra,
});

describe('ServerRailComponent', () => {
  beforeEach(() => localStorage.clear());

  async function setup(servers: ServerSummary[], selectedId: number | null = null) {
    TestBed.configureTestingModule({ imports: [ServerRailComponent], providers: [provideZonelessChangeDetection()] });
    const fixture = TestBed.createComponent(ServerRailComponent);
    fixture.componentRef.setInput('servers', servers);
    fixture.componentRef.setInput('selectedId', selectedId);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    const names = () => Array.from(el.querySelectorAll('.srv-name')).map((n) => n.textContent?.trim());
    return { fixture, el, names };
  }

  it('conta os online e marca o selecionado', async () => {
    const { el } = await setup([srv(1, 'a'), srv(2, 'b', { status: 'OFFLINE' })], 2);
    expect(el.querySelector('.rail-count')?.textContent).toContain('1/2 online');
    expect(el.querySelector('.srv.selected .srv-name')?.textContent).toBe('b');
  });

  it('agrupa por tipo só quando há Tomcat e Docker', async () => {
    const { fixture, el } = await setup([srv(1, 'a'), srv(2, 'b')]);
    expect(el.querySelectorAll('.rail-group').length).toBe(0);
    fixture.componentRef.setInput('servers', [srv(1, 'a'), srv(2, 'dk', { type: 'DOCKER', tomcatVersion: undefined })]);
    await fixture.whenStable();
    expect(Array.from(el.querySelectorAll('.rail-group-name')).map((g) => g.textContent?.trim())).toEqual(['Tomcat', 'Docker']);
  });

  it('busca aparece a partir de 6 servidores e filtra pelo nome', async () => {
    const few = await setup([srv(1, 'a')]);
    expect(few.el.querySelector('.rail-search')).toBeNull();
    TestBed.resetTestingModule();

    const { fixture, el, names } = await setup(
      ['app01', 'app02', 'Batch', 'db', 'web', 'APP03'].map((n, i) => srv(i + 1, n)),
    );
    const input = el.querySelector('.rail-search') as HTMLInputElement;
    input.value = 'app';
    input.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    expect(names()).toEqual(['app01', 'app02', 'APP03']);

    input.value = 'zzz';
    input.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    expect(el.querySelector('.rail-none')?.textContent).toContain('Nenhum servidor encontrado.');
  });

  const mixed = [srv(1, 'a'), srv(2, 'b'), srv(3, 'dk', { type: 'DOCKER' })];
  const toggles = (el: HTMLElement) => Array.from(el.querySelectorAll<HTMLButtonElement>('.rail-group-toggle'));

  it('clique no título fecha e abre o grupo, e a escolha é lembrada', async () => {
    const first = await setup(mixed);
    expect(toggles(first.el).map((b) => b.querySelector('.rail-group-count')?.textContent)).toEqual(['2', '1']);
    toggles(first.el)[0].click();
    await first.fixture.whenStable();
    expect(first.names()).toEqual(['dk']);
    expect(toggles(first.el)[0].getAttribute('aria-expanded')).toBe('false');
    TestBed.resetTestingModule();

    const again = await setup(mixed);
    expect(again.names()).toEqual(['dk']);
    toggles(again.el)[0].click();
    await again.fixture.whenStable();
    expect(again.names()).toEqual(['a', 'b', 'dk']);
  });

  it('grupo fechado não esconde servidores quando há um único tipo', async () => {
    localStorage.setItem('lt.closedGroups', 'Tomcat');
    const { names } = await setup([srv(1, 'a')]);
    expect(names()).toEqual(['a']);
  });

  it('busca mostra os resultados de grupos fechados', async () => {
    localStorage.setItem('lt.closedGroups', 'Tomcat,Docker');
    const { fixture, el, names } = await setup([
      ...['app1', 'app2', 'app3', 'web'].map((n, i) => srv(i + 10, n)),
      srv(20, 'app-dk', { type: 'DOCKER' }),
      srv(21, 'db', { type: 'DOCKER' }),
    ]);
    expect(names()).toEqual([]);
    const input = el.querySelector('.rail-search') as HTMLInputElement;
    input.value = 'app';
    input.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    expect(names()).toEqual(['app1', 'app2', 'app3', 'app-dk']);
  });

  const filterButton = (el: HTMLElement) => el.querySelector<HTMLButtonElement>('.rail-filter');
  /** Abre o menu do filtro e devolve os itens (as categorias e, com filtro ligado, "Limpar filtro"). */
  async function openFilter(fixture: { whenStable(): Promise<unknown> }, el: HTMLElement) {
    filterButton(el)!.click();
    await fixture.whenStable();
    return menuItems();
  }
  const menuItems = () => Array.from(document.querySelectorAll<HTMLButtonElement>('.mat-mdc-menu-panel [mat-menu-item]'));
  const optionText = (b: HTMLElement) => [b.querySelector('.cat-tag')?.textContent?.trim(), b.querySelector('.cat-count')?.textContent?.trim()];
  const categorized = [
    srv(1, 'a', { category: 'TESTE' }),
    srv(2, 'b', { category: 'PRODUCAO' }),
    srv(3, 'c'),
    srv(4, 'dk', { type: 'DOCKER', category: 'PRODUCAO' }),
  ];

  it('mostra a tag só de quem tem categoria', async () => {
    const { el } = await setup([srv(1, 'a', { category: 'HOMOLOGACAO' }), srv(2, 'b', { category: null })]);
    const rows = el.querySelectorAll('.srv');
    expect(rows[0].querySelector('.cat-tag')?.textContent?.trim()).toBe('Homologação');
    expect(rows[1].querySelector('.cat-tag')).toBeNull();
  });

  it('sem categoria em uso não há filtro', async () => {
    const { el } = await setup([srv(1, 'a')]);
    expect(filterButton(el)).toBeNull();
  });

  it('filtra por uma ou mais categorias e volta a mostrar todos', async () => {
    const { fixture, el, names } = await setup(categorized);
    const [prod, teste, ...others] = await openFilter(fixture, el);
    expect(others).toEqual([]);
    expect([optionText(prod), optionText(teste)]).toEqual([['Produção', '2'], ['Teste', '1']]);
    expect(prod.getAttribute('role')).toBe('menuitemcheckbox');
    prod.click();
    await fixture.whenStable();
    expect(names()).toEqual(['b', 'dk']);
    expect(prod.getAttribute('aria-checked')).toBe('true');
    expect(filterButton(el)!.classList).toContain('on');
    expect(filterButton(el)!.getAttribute('aria-label')).toBe('Filtrar por categoria: Produção');
    // o menu continua aberto para marcar outra
    teste.click();
    await fixture.whenStable();
    expect(names()).toEqual(['a', 'b', 'dk']);
    prod.click();
    teste.click();
    await fixture.whenStable();
    expect(names()).toEqual(['a', 'b', 'c', 'dk']);
    expect(filterButton(el)!.classList).not.toContain('on');
  });

  it('Limpar filtro volta a mostrar todos', async () => {
    const { fixture, el, names } = await setup(categorized);
    (await openFilter(fixture, el))[0].click();
    await fixture.whenStable();
    const clear = menuItems().at(-1)!;
    expect(clear.textContent?.trim()).toBe('Limpar filtro');
    clear.click();
    await fixture.whenStable();
    expect(names()).toEqual(['a', 'b', 'c', 'dk']);
  });

  it('filtro abre grupos fechados e combina com a busca', async () => {
    localStorage.setItem('lt.closedGroups', 'Tomcat,Docker');
    const { fixture, el, names } = await setup([...categorized, srv(5, 'b2'), srv(6, 'e')]);
    (await openFilter(fixture, el))[0].click();
    await fixture.whenStable();
    expect(names()).toEqual(['b', 'dk']);
    const input = el.querySelector('.rail-search') as HTMLInputElement;
    input.value = 'b';
    input.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    expect(names()).toEqual(['b']);
  });

  it('categoria ligada que some da lista deixa de filtrar', async () => {
    const { fixture, el, names } = await setup(categorized);
    (await openFilter(fixture, el))[1].click();
    await fixture.whenStable();
    expect(names()).toEqual(['a']);
    fixture.componentRef.setInput('servers', [srv(2, 'b', { category: 'PRODUCAO' }), srv(3, 'c')]);
    await fixture.whenStable();
    expect(names()).toEqual(['b', 'c']);
  });

  it('lista vazia mostra a mensagem recebida', async () => {
    const { fixture, el } = await setup([]);
    fixture.componentRef.setInput('emptyMessage', 'Nenhum servidor cadastrado.');
    await fixture.whenStable();
    expect(el.querySelector('.rail-empty')?.textContent).toContain('Nenhum servidor cadastrado.');
  });

  it('clique emite o id escolhido', async () => {
    const { fixture, el } = await setup([srv(1, 'a'), srv(7, 'b')]);
    const picked: number[] = [];
    fixture.componentInstance.picked.subscribe((id) => picked.push(id));
    (el.querySelectorAll('.srv')[1] as HTMLButtonElement).click();
    expect(picked).toEqual([7]);
  });

  it('botão de atualizar emite reload e fica desabilitado enquanto carrega', async () => {
    const { fixture, el } = await setup([srv(1, 'a')]);
    let reloads = 0;
    fixture.componentInstance.reload.subscribe(() => reloads++);
    const btn = el.querySelector('.rail-reload') as HTMLButtonElement;
    btn.click();
    expect(reloads).toBe(1);
    fixture.componentRef.setInput('loading', true);
    await fixture.whenStable();
    expect(btn.disabled).toBe(true);
    expect(btn.classList).toContain('spinning');
  });

  it('classe open acompanha a entrada', async () => {
    const { fixture, el } = await setup([srv(1, 'a')]);
    expect(el.classList.contains('open')).toBe(false);
    fixture.componentRef.setInput('open', true);
    await fixture.whenStable();
    expect(el.classList.contains('open')).toBe(true);
  });
});
