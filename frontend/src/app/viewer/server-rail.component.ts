import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { MatMenuModule } from '@angular/material/menu';
import { CATEGORIES, CATEGORY_LABEL, ServerCategory, ServerSummary } from '../core/models';

/** A partir de quantos servidores a barra mostra o campo de busca. */
const SEARCH_FROM = 6;

/** Grupos fechados pelo usuário, separados por vírgula. */
const CLOSED_KEY = 'lt.closedGroups';

/**
 * Barra de servidores do visualizador: lista agrupada por tipo, com filtro por categoria e busca quando a lista é longa.
 * Em telas estreitas vira uma folha inferior, visível enquanto `open` for true.
 */
@Component({
  selector: 'app-server-rail',
  imports: [MatMenuModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { role: 'complementary', 'aria-label': 'Servidores', '[class.open]': 'open()' },
  templateUrl: './server-rail.component.html',
  styleUrl: './server-rail.component.scss',
})
export class ServerRailComponent {
  readonly servers = input.required<ServerSummary[]>();
  readonly selectedId = input<number | null>(null);
  readonly open = input(false);
  /** Texto exibido quando não há nenhum servidor. */
  readonly emptyMessage = input('Nenhum servidor disponível.');
  /** Enquanto true, o botão de atualizar gira e fica desabilitado. */
  readonly loading = input(false);
  readonly picked = output<number>();
  /** Pedido para recarregar a lista de servidores. */
  readonly reload = output<void>();
  /** Pedido para recolher a barra (telas largas). */
  readonly collapse = output<void>();

  protected readonly query = signal('');
  protected readonly showSearch = computed(() => this.servers().length >= SEARCH_FROM);
  protected readonly onlineCount = computed(() => this.servers().filter((s) => s.status === 'ONLINE').length);

  /** Texto da busca normalizado; vazio quando não há busca em andamento. */
  private readonly term = computed(() => (this.showSearch() ? this.query().trim().toLocaleLowerCase('pt-BR') : ''));

  protected readonly categoryLabel = CATEGORY_LABEL;
  /** Categorias em uso na lista: só elas aparecem no menu do filtro. */
  protected readonly categories = computed(() => CATEGORIES.filter((c) => this.servers().some((s) => s.category === c)));
  private readonly pickedCategories = signal<ReadonlySet<ServerCategory>>(new Set());
  /** Categorias ligadas no filtro, sem as que deixaram de existir na lista. */
  protected readonly activeCategories = computed(
    () => new Set(this.categories().filter((c) => this.pickedCategories().has(c))),
  );

  /** Rótulo do botão de filtro, com as categorias ligadas. */
  protected readonly filterLabel = computed(() => {
    const on = [...this.activeCategories()].map((c) => CATEGORY_LABEL[c]).join(', ');
    return on ? `Filtrar por categoria: ${on}` : 'Filtrar por categoria';
  });

  /** Há busca ou filtro por categoria em andamento. */
  protected readonly filtering = computed(() => this.term() !== '' || this.activeCategories().size > 0);

  private readonly closedGroups = signal<ReadonlySet<string>>(
    new Set((localStorage.getItem(CLOSED_KEY) ?? '').split(',').filter(Boolean)),
  );

  /**
   * Servidores que casam com a busca e o filtro, agrupados por tipo (grupos vazios ficam de fora).
   * Durante a busca ou o filtro, ou quando há um único grupo (sem título para reabrir), tudo aparece aberto.
   */
  protected readonly groups = computed(() => {
    const q = this.term();
    const cats = this.activeCategories();
    const list = this.servers().filter(
      (s) =>
        s.name.toLocaleLowerCase('pt-BR').includes(q) && (cats.size === 0 || (s.category != null && cats.has(s.category))),
    );
    const filtering = this.filtering();
    const closed = this.closedGroups();
    const groups = [
      { label: 'Tomcat', servers: list.filter((s) => s.type !== 'DOCKER') },
      { label: 'Docker', servers: list.filter((s) => s.type === 'DOCKER') },
    ].filter((g) => g.servers.length > 0);
    return groups.map((g) => ({ ...g, open: filtering || groups.length === 1 || !closed.has(g.label) }));
  });

  protected toggleGroup(label: string): void {
    const closed = new Set(this.closedGroups());
    if (!closed.delete(label)) closed.add(label);
    this.closedGroups.set(closed);
    localStorage.setItem(CLOSED_KEY, [...closed].join(','));
  }

  /** Liga ou desliga a categoria; com várias ligadas, aparecem os servidores de qualquer uma delas. */
  protected toggleCategory(c: ServerCategory): void {
    const picked = new Set(this.activeCategories());
    if (!picked.delete(c)) picked.add(c);
    this.pickedCategories.set(picked);
  }

  protected clearCategories(): void {
    this.pickedCategories.set(new Set());
  }

  protected categoryCount(c: ServerCategory): number {
    return this.servers().filter((s) => s.category === c).length;
  }

  protected onQuery(e: Event): void {
    this.query.set((e.target as HTMLInputElement).value);
  }
}
