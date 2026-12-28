import { ChangeDetectionStrategy, Component, computed, effect, input, output, signal } from '@angular/core';
import { MatMenuModule } from '@angular/material/menu';
import { CATEGORIES, CATEGORY_LABEL, ServerCategory, ServerSummary } from '../core/models';

/**
 * Botão com menu de seleção múltipla para filtrar servidores por categoria.
 * Só aparece quando há ao menos um servidor com categoria definida; categorias
 * marcadas que deixem de existir na lista são descartadas automaticamente.
 */
@Component({
  selector: 'app-server-category-filter',
  imports: [MatMenuModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (categories().length > 0) {
      <button
        type="button"
        class="cat-filter"
        [class.on]="activeCategories().size > 0"
        [matMenuTriggerFor]="filterMenu"
        [attr.aria-label]="filterLabel()"
        [title]="filterLabel()"
      >
        <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
          <path d="M4 5h16l-6 8v6l-4-2v-4z" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" />
        </svg>
      </button>

      <mat-menu #filterMenu="matMenu" xPosition="before">
        @for (c of categories(); track c) {
          <button
            mat-menu-item
            type="button"
            role="menuitemcheckbox"
            [attr.aria-checked]="activeCategories().has(c)"
            (click)="toggleCategory(c); $event.stopPropagation()"
          >
            <span class="cat-option">
              <span class="cat-check" [class.on]="activeCategories().has(c)" aria-hidden="true">
                @if (activeCategories().has(c)) {
                  <svg viewBox="0 0 24 24" width="12" height="12">
                    <path d="M5 12l5 5 9-10" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                }
              </span>
              <span class="cat-tag" [attr.data-cat]="c">{{ categoryLabel[c] }}</span>
              <span class="cat-count">{{ categoryCount(c) }}</span>
            </span>
          </button>
        }
        @if (activeCategories().size > 0) {
          <button mat-menu-item type="button" (click)="clearCategories()">Limpar filtro</button>
        }
      </mat-menu>
    }
  `,
  styles: `
    :host {
      display: contents;
    }

    .cat-filter {
      flex: none;
      display: inline-grid;
      place-items: center;
      width: var(--ctl-h, 36px);
      height: var(--ctl-h, 36px);
      padding: 0;
      color: var(--lt-signal);
      background: transparent;
      border: 1px solid var(--lt-line);
      border-radius: 6px;
      cursor: pointer;
      transition: background-color 120ms, color 120ms, border-color 120ms;

      svg {
        display: block;
      }

      &:hover {
        background: color-mix(in srgb, var(--lt-signal) 8%, transparent);
      }

      &:focus-visible {
        outline: 2px solid var(--lt-signal);
        outline-offset: 1px;
      }

      &.on {
        color: #ffffff;
        background: var(--lt-signal-fill);
        border-color: var(--lt-signal-fill);

        &:hover {
          background: color-mix(in srgb, var(--lt-signal-fill) 88%, #000000);
        }
      }
    }

    .cat-option {
      display: flex;
      align-items: center;
      gap: 10px;
    }

    .cat-count {
      margin-left: auto;
      padding-left: 16px;
      font-size: 0.75rem;
      color: var(--lt-ink-soft);
    }

    .cat-check {
      flex: none;
      display: grid;
      place-items: center;
      width: 16px;
      height: 16px;
      box-sizing: border-box;
      border: 1.5px solid var(--lt-offline);
      border-radius: 3px;

      &.on {
        color: #ffffff;
        background: var(--lt-signal-fill);
        border-color: var(--lt-signal-fill);
      }
    }
  `,
})
export class ServerCategoryFilterComponent {
  readonly servers = input.required<ServerSummary[]>();
  /** Emite o conjunto de categorias ativas sempre que o filtro ou a lista de servidores muda. */
  readonly activeChange = output<ReadonlySet<ServerCategory>>();

  protected readonly categoryLabel = CATEGORY_LABEL;

  /** Categorias em uso na lista: só elas aparecem no menu do filtro. */
  protected readonly categories = computed(() =>
    CATEGORIES.filter((c) => this.servers().some((s) => s.category === c)),
  );

  private readonly pickedCategories = signal<ReadonlySet<ServerCategory>>(new Set());

  /** Categorias ligadas no filtro, sem as que deixaram de existir na lista. */
  readonly activeCategories = computed<ReadonlySet<ServerCategory>>(
    () => new Set(this.categories().filter((c) => this.pickedCategories().has(c))),
  );

  /** Rótulo do botão de filtro, com as categorias ligadas. */
  protected readonly filterLabel = computed(() => {
    const on = [...this.activeCategories()].map((c) => CATEGORY_LABEL[c]).join(', ');
    return on ? `Filtrar por categoria: ${on}` : 'Filtrar por categoria';
  });

  constructor() {
    effect(() => {
      this.activeChange.emit(this.activeCategories());
    });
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
}

/** Filtra uma lista de servidores pelas categorias selecionadas; conjunto vazio devolve todos. */
export function filterServersByCategory(
  servers: ServerSummary[],
  categories: ReadonlySet<ServerCategory>,
): ServerSummary[] {
  if (categories.size === 0) return servers;
  return servers.filter((s) => s.category != null && categories.has(s.category));
}
