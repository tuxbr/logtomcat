import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { ServerCategory, ServerSummary } from '../core/models';
import { ServerCategoryFilterComponent, filterServersByCategory } from './server-category-filter.component';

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

const CATEGORIZED: ServerSummary[] = [
  srv(1, 'a', { category: 'TESTE' }),
  srv(2, 'b', { category: 'PRODUCAO' }),
  srv(3, 'c'),
  srv(4, 'dk', { type: 'DOCKER', category: 'PRODUCAO' }),
];

describe('ServerCategoryFilterComponent', () => {
  async function setup(servers: ServerSummary[]) {
    TestBed.configureTestingModule({
      imports: [ServerCategoryFilterComponent],
      providers: [provideZonelessChangeDetection()],
    });
    const fixture = TestBed.createComponent(ServerCategoryFilterComponent);
    const emitted: ReadonlySet<ServerCategory>[] = [];
    fixture.componentInstance.activeChange.subscribe((cats) => emitted.push(cats));
    fixture.componentRef.setInput('servers', servers);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    return { fixture, el, emitted, c: fixture.componentInstance };
  }

  const filterButton = (el: HTMLElement) => el.querySelector<HTMLButtonElement>('.cat-filter');
  const menuItems = () =>
    Array.from(document.querySelectorAll<HTMLButtonElement>('.mat-mdc-menu-panel [mat-menu-item]'));
  const optionText = (b: HTMLElement) => [
    b.querySelector('.cat-tag')?.textContent?.trim(),
    b.querySelector('.cat-count')?.textContent?.trim(),
  ];

  async function openFilter(fixture: { whenStable(): Promise<unknown> }, el: HTMLElement) {
    filterButton(el)!.click();
    await fixture.whenStable();
    return menuItems();
  }

  it('não aparece quando nenhum servidor tem categoria', async () => {
    const { el } = await setup([srv(1, 'a'), srv(2, 'b', { category: null })]);
    expect(filterButton(el)).toBeNull();
  });

  it('filtra por uma ou mais categorias e volta a mostrar todos', async () => {
    const { fixture, el, emitted } = await setup(CATEGORIZED);
    const [prod, teste, ...others] = await openFilter(fixture, el);
    expect(others).toEqual([]);
    expect([optionText(prod), optionText(teste)]).toEqual([
      ['Produção', '2'],
      ['Teste', '1'],
    ]);
    expect(prod.getAttribute('role')).toBe('menuitemcheckbox');

    prod.click();
    await fixture.whenStable();
    expect([...emitted.at(-1)!]).toEqual(['PRODUCAO']);
    expect(prod.getAttribute('aria-checked')).toBe('true');
    expect(filterButton(el)!.classList).toContain('on');
    expect(filterButton(el)!.getAttribute('aria-label')).toBe('Filtrar por categoria: Produção');

    // menu continua aberto para marcar outra
    teste.click();
    await fixture.whenStable();
    expect([...emitted.at(-1)!]).toEqual(['PRODUCAO', 'TESTE']);

    prod.click();
    teste.click();
    await fixture.whenStable();
    expect([...emitted.at(-1)!]).toEqual([]);
    expect(filterButton(el)!.classList).not.toContain('on');
  });

  it('Limpar filtro limpa a seleção', async () => {
    const { fixture, el, emitted } = await setup(CATEGORIZED);
    (await openFilter(fixture, el))[0].click();
    await fixture.whenStable();
    const clear = menuItems().at(-1)!;
    expect(clear.textContent?.trim()).toBe('Limpar filtro');
    clear.click();
    await fixture.whenStable();
    expect([...emitted.at(-1)!]).toEqual([]);
    expect(filterButton(el)!.classList).not.toContain('on');
  });

  it('categoria ligada que some da lista deixa de filtrar', async () => {
    const { fixture, el, emitted } = await setup(CATEGORIZED);
    (await openFilter(fixture, el))[1].click();
    await fixture.whenStable();
    expect([...emitted.at(-1)!]).toEqual(['TESTE']);

    fixture.componentRef.setInput('servers', [srv(2, 'b', { category: 'PRODUCAO' }), srv(3, 'c')]);
    await fixture.whenStable();
    expect([...emitted.at(-1)!]).toEqual([]);
    expect(filterButton(el)!.classList).not.toContain('on');
  });

  it('filterServersByCategory filtra pela interseção ou devolve todos quando vazio', () => {
    expect(filterServersByCategory(CATEGORIZED, new Set())).toEqual(CATEGORIZED);
    expect(filterServersByCategory(CATEGORIZED, new Set(['PRODUCAO'])).map((s) => s.name)).toEqual(['b', 'dk']);
    expect(filterServersByCategory(CATEGORIZED, new Set(['PRODUCAO', 'TESTE'])).map((s) => s.name)).toEqual([
      'a',
      'b',
      'dk',
    ]);
  });
});
