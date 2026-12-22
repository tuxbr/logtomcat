import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { ServerSummary } from '../core/models';

/** A partir de quantos servidores a barra mostra o campo de busca. */
const SEARCH_FROM = 6;

/** Grupos fechados pelo usuário, separados por vírgula. */
const CLOSED_KEY = 'lt.closedGroups';

/**
 * Barra de servidores do visualizador: lista agrupada por tipo, com busca quando a lista é longa.
 * Em telas estreitas vira uma folha inferior, visível enquanto `open` for true.
 */
@Component({
  selector: 'app-server-rail',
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
  protected readonly searching = computed(() => this.term() !== '');

  private readonly closedGroups = signal<ReadonlySet<string>>(
    new Set((localStorage.getItem(CLOSED_KEY) ?? '').split(',').filter(Boolean)),
  );

  /**
   * Servidores que casam com a busca, agrupados por tipo (grupos vazios ficam de fora).
   * Durante a busca, ou quando há um único grupo (sem título para reabrir), tudo aparece aberto.
   */
  protected readonly groups = computed(() => {
    const q = this.term();
    const list = q ? this.servers().filter((s) => s.name.toLocaleLowerCase('pt-BR').includes(q)) : this.servers();
    const closed = this.closedGroups();
    const groups = [
      { label: 'Tomcat', servers: list.filter((s) => s.type !== 'DOCKER') },
      { label: 'Docker', servers: list.filter((s) => s.type === 'DOCKER') },
    ].filter((g) => g.servers.length > 0);
    return groups.map((g) => ({ ...g, open: q !== '' || groups.length === 1 || !closed.has(g.label) }));
  });

  protected toggleGroup(label: string): void {
    const closed = new Set(this.closedGroups());
    if (!closed.delete(label)) closed.add(label);
    this.closedGroups.set(closed);
    localStorage.setItem(CLOSED_KEY, [...closed].join(','));
  }

  protected onQuery(e: Event): void {
    this.query.set((e.target as HTMLInputElement).value);
  }
}
