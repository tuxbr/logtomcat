import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  signal,
  viewChild,
  viewChildren,
} from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Subscription } from 'rxjs';
import { ApiService } from '../core/api.service';
import { ServerSummary } from '../core/models';
import { ViewerComponent, ViewerPaneState } from './viewer.component';

/** Limite de abas simultâneas: preserva vagas livres de conexão HTTP/1.1 além dos streams ao vivo. */
export const MAX_TABS = 4;

interface ViewerTab {
  id: number;
  state: ViewerPaneState;
}

const EMPTY_STATE: ViewerPaneState = {
  serverName: null,
  file: null,
  mode: 'live',
  liveActive: false,
  paused: false,
  connectionLost: false,
  errorCount: 0,
};

const MIN_SPLIT = 25;
const MAX_SPLIT = 75;

/**
 * Área de trabalho do visualizador: gerencia abas internas independentes (até MAX_TABS)
 * e visualização lado a lado (Split View) compartilhando uma única consulta a /api/servers.
 */
@Component({
  selector: 'app-viewer-workspace',
  imports: [ViewerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(document:keydown)': 'onKeydown($event)',
  },
  template: `
    <div class="ws-bar">
      <div class="tabs" role="tablist" aria-label="Abas de logs">
        @for (tab of tabs(); track tab.id) {
          <div
            class="tab"
            role="tab"
            [tabIndex]="tab.id === activeTabId() ? 0 : -1"
            [attr.aria-selected]="tab.id === activeTabId()"
            [class.active]="tab.id === activeTabId()"
            [class.in-split]="split() && isVisible(tab.id)"
            [title]="tabTitle(tab)"
            (click)="selectTab(tab.id)"
            (keydown.enter)="selectTab(tab.id)"
            (keydown.space)="$event.preventDefault(); selectTab(tab.id)"
            (auxclick)="$event.button === 1 && closeTab(tab.id, $event)"
          >
            @if (split() && tab.id === leftTabId()) {
              <span class="slot" title="Painel esquerdo">E</span>
            } @else if (split() && tab.id === rightTabId()) {
              <span class="slot" title="Painel direito">D</span>
            }
            @if (tab.state.liveActive) {
              <span
                class="tab-live"
                [class.paused]="tab.state.paused || tab.state.connectionLost"
                aria-hidden="true"
              ></span>
            }
            <span class="tab-label">{{ tabLabel(tab) }}</span>
            @if (tab.state.errorCount > 0) {
              <span class="tab-err" [title]="tab.state.errorCount + ' erro(s)'">
                {{ tab.state.errorCount.toLocaleString('pt-BR') }}
              </span>
            }
            @if (tabs().length > 1) {
              <button
                type="button"
                class="tab-close"
                aria-label="Fechar aba"
                title="Fechar aba"
                (click)="closeTab(tab.id, $event)"
              >
                <svg viewBox="0 0 16 16" width="12" height="12" aria-hidden="true">
                  <path d="M4 4l8 8M12 4l-8 8" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
                </svg>
              </button>
            }
          </div>
        }

        <button
          type="button"
          class="tab-add"
          [disabled]="!canAddTab()"
          aria-label="Nova aba"
          aria-keyshortcuts="Alt+T"
          [title]="canAddTab() ? 'Nova aba (Alt+T)' : 'Limite de ' + maxTabs + ' abas atingido'"
          (click)="addTab()"
        >
          <svg viewBox="0 0 16 16" width="14" height="14" aria-hidden="true">
            <path d="M8 3v10M3 8h10" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" />
          </svg>
        </button>
      </div>

      <div class="ws-actions">
        @if (split()) {
          <button
            type="button"
            class="ws-btn"
            aria-label="Inverter painéis"
            title="Inverter painéis"
            (click)="swapPanes()"
          >
            <svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
              <path
                d="M7 7h12m0 0-3-3m3 3-3 3M17 17H5m0 0 3-3m-3 3 3 3"
                fill="none"
                stroke="currentColor"
                stroke-width="1.9"
                stroke-linecap="round"
                stroke-linejoin="round"
              />
            </svg>
          </button>
        }
        <button
          type="button"
          class="ws-btn split-toggle"
          [class.on]="split()"
          [attr.aria-pressed]="split()"
          aria-label="Lado a lado"
          aria-keyshortcuts="Alt+D"
          [title]="split() ? 'Sair do modo lado a lado (Alt+D)' : 'Abrir dois logs lado a lado (Alt+D)'"
          (click)="toggleSplit()"
        >
          <svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
            <rect x="3" y="4" width="18" height="16" rx="2" fill="none" stroke="currentColor" stroke-width="1.8" />
            <path d="M12 4v16" stroke="currentColor" stroke-width="1.8" />
          </svg>
          <span class="lbl">Lado a lado</span>
        </button>
      </div>
    </div>

    <div
      #panesEl
      class="panes"
      [class.is-split]="split()"
      [class.resizing]="resizing()"
      [style.--split-left]="splitRatio()"
    >
      @for (tab of tabs(); track tab.id) {
        <div
          class="pane"
          [attr.data-tab-id]="tab.id"
          [class.pane-left]="split() && tab.id === leftTabId()"
          [class.pane-right]="split() && tab.id === rightTabId()"
          [class.pane-active]="split() && tab.id === activeTabId()"
          [hidden]="!isVisible(tab.id)"
          (pointerdown)="focusTab(tab.id)"
          (focusin)="focusTab(tab.id)"
        >
          <app-viewer
            [active]="tab.id === activeTabId()"
            [managedServers]="true"
            [externalServers]="servers()"
            [externalServersLoaded]="serversLoaded()"
            [externalServersLoading]="serversLoading()"
            [externalServersError]="serversError()"
            (reloadServersRequest)="loadServers()"
            (paneStateChange)="onPaneState(tab.id, $event)"
          />
        </div>
      }

      @if (split()) {
        <div
          class="splitter"
          role="separator"
          aria-orientation="vertical"
          aria-label="Redimensionar painéis"
          title="Arraste para redimensionar (duplo clique para 50/50)"
          (pointerdown)="startResize($event)"
          (dblclick)="resetSplit()"
        ></div>
      }
    </div>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      height: 100%;
      min-height: 0;
    }

    .ws-bar {
      flex: none;
      display: flex;
      align-items: center;
      gap: 8px;
      min-height: 38px;
      padding: 4px 12px 0;
      background: var(--lt-paper);
      border-bottom: 1px solid var(--lt-line);
    }

    .tabs {
      flex: 1;
      min-width: 0;
      display: flex;
      align-items: flex-end;
      gap: 4px;
      overflow-x: auto;
      scrollbar-width: thin;
    }

    .tab {
      flex: 0 1 240px;
      min-width: 110px;
      display: inline-flex;
      align-items: center;
      gap: 6px;
      height: 32px;
      padding: 0 8px 0 10px;
      font-size: 0.82rem;
      font-weight: 500;
      color: var(--lt-ink-soft);
      background: var(--lt-concrete);
      border: 1px solid var(--lt-line);
      border-bottom: 0;
      border-radius: 7px 7px 0 0;
      cursor: pointer;
      user-select: none;
      transition: background-color 120ms, color 120ms, border-color 120ms;

      &:hover {
        color: var(--lt-ink);
        background: light-dark(#f2f5f7, #1a2a33);
      }

      &.in-split {
        color: var(--lt-ink);
        background: light-dark(#f4f7f9, #182730);
      }

      &.active {
        color: var(--lt-ink);
        font-weight: 640;
        background: light-dark(#ffffff, #20313b);
        border-color: var(--lt-line);
        box-shadow: inset 0 2px 0 var(--lt-signal);
      }

      &:focus-visible {
        outline: 2px solid var(--lt-signal);
        outline-offset: -2px;
      }
    }

    .slot {
      flex: none;
      display: inline-grid;
      place-items: center;
      width: 16px;
      height: 16px;
      font: 700 0.66rem var(--lt-mono);
      color: var(--lt-signal);
      background: light-dark(#d3eef1, #17454e);
      border-radius: 4px;
    }

    .tab-live {
      flex: none;
      width: 7px;
      height: 7px;
      border-radius: 50%;
      background: var(--lt-online);

      &.paused { background: var(--lt-offline); }
    }

    .tab-label {
      flex: 1;
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .tab-err {
      flex: none;
      padding: 0 5px;
      font: 700 0.68rem var(--lt-mono);
      line-height: 16px;
      color: light-dark(#9c2219, #ffb4ad);
      background: light-dark(#fbdedb, #4a211f);
      border-radius: 999px;
      font-variant-numeric: tabular-nums;
    }

    .tab-close {
      flex: none;
      display: inline-grid;
      place-items: center;
      width: 18px;
      height: 18px;
      padding: 0;
      color: var(--lt-ink-soft);
      background: transparent;
      border: 0;
      border-radius: 4px;
      cursor: pointer;

      &:hover {
        color: var(--lt-ink);
        background: light-dark(rgba(23, 37, 45, 0.1), rgba(223, 232, 236, 0.14));
      }
    }

    .tab-add {
      flex: none;
      display: inline-grid;
      place-items: center;
      width: 28px;
      height: 28px;
      margin-bottom: 3px;
      padding: 0;
      color: var(--lt-ink-soft);
      background: transparent;
      border: 1px solid transparent;
      border-radius: 6px;
      cursor: pointer;

      &:hover:not(:disabled) {
        color: var(--lt-ink);
        background: var(--lt-concrete);
        border-color: var(--lt-line);
      }

      &:disabled {
        opacity: 0.4;
        cursor: default;
      }
    }

    .ws-actions {
      flex: none;
      display: flex;
      align-items: center;
      gap: 6px;
      margin-bottom: 4px;
    }

    .ws-btn {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 6px;
      height: 28px;
      padding: 0 8px;
      font: 550 0.78rem var(--lt-sans);
      color: var(--lt-ink);
      background: var(--lt-field);
      border: 1px solid var(--lt-line);
      border-radius: 6px;
      cursor: pointer;
      transition: background-color 120ms, border-color 120ms, color 120ms;

      &:hover {
        background: var(--lt-concrete);
      }

      &.on {
        color: #ffffff;
        background: var(--lt-signal-fill);
        border-color: var(--lt-signal-fill);
      }
    }

    .panes {
      flex: 1;
      min-height: 0;
      display: flex;
      position: relative;
    }

    .pane {
      flex: 1;
      min-width: 0;
      min-height: 0;
      display: flex;
      flex-direction: column;
    }

    .pane[hidden] {
      display: none !important;
    }

    .panes.is-split {
      display: grid;
      grid-template-columns: minmax(280px, calc(var(--split-left, 50) * 1% - 3px)) 6px minmax(280px, 1fr);
      grid-template-rows: minmax(0, 1fr);
    }

    .panes.is-split .pane-left { grid-column: 1; grid-row: 1; }
    .panes.is-split .pane-right { grid-column: 3; grid-row: 1; }

    .panes.is-split .pane {
      border-top: 2px solid transparent;
      transition: border-color 120ms;
    }

    .panes.is-split .pane.pane-active {
      border-top-color: var(--lt-signal);
    }

    .splitter {
      grid-column: 2;
      grid-row: 1;
      position: relative;
      cursor: col-resize;
      background: var(--lt-line);
      touch-action: none;
      transition: background-color 120ms;

      &::after {
        content: '';
        position: absolute;
        left: 2px;
        top: 50%;
        width: 2px;
        height: 36px;
        transform: translateY(-50%);
        border-radius: 2px;
        background: var(--lt-ink-soft);
        opacity: 0.45;
      }

      &:hover,
      .panes.resizing & {
        background: var(--lt-signal-fill);
      }

      &:hover::after,
      .panes.resizing &::after {
        background: #ffffff;
        opacity: 0.9;
      }
    }

    .panes.resizing {
      user-select: none;
      cursor: col-resize;
    }

    @media (max-width: 900px) {
      .ws-bar { padding: 4px 8px 0; }
      .split-toggle .lbl { display: none; }
      .tab { flex: 0 1 180px; min-width: 90px; }

      .panes.is-split {
        grid-template-columns: minmax(0, 1fr);
        grid-template-rows: minmax(260px, 1fr) minmax(260px, 1fr);
        overflow-y: auto;
      }

      .panes.is-split .pane-left { grid-column: 1; grid-row: 1; }
      .panes.is-split .pane-right {
        grid-column: 1;
        grid-row: 2;
        border-top: 2px solid var(--lt-line);
      }
      .panes.is-split .pane-right.pane-active { border-top-color: var(--lt-signal); }
      .splitter { display: none; }
    }
  `,
})
export class ViewerWorkspaceComponent {
  private readonly api = inject(ApiService);
  private readonly dialog = inject(MatDialog);
  private readonly injector = inject(Injector);
  private readonly viewers = viewChildren(ViewerComponent);
  private readonly panesEl = viewChild<ElementRef<HTMLElement>>('panesEl');

  protected readonly maxTabs = MAX_TABS;
  private nextId = 1;
  private serversRequest?: Subscription;
  private stopResize?: () => void;

  protected readonly servers = signal<ServerSummary[]>([]);
  protected readonly serversLoaded = signal(false);
  protected readonly serversLoading = signal(false);
  protected readonly serversError = signal<string | null>(null);

  protected readonly tabs = signal<ViewerTab[]>([{ id: 1, state: EMPTY_STATE }]);
  protected readonly activeTabId = signal(1);
  protected readonly split = signal(false);
  protected readonly leftTabId = signal(1);
  protected readonly rightTabId = signal<number | null>(null);
  protected readonly splitRatio = signal(50);
  protected readonly resizing = signal(false);

  protected readonly canAddTab = computed(() => this.tabs().length < MAX_TABS);

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.serversRequest?.unsubscribe();
      this.stopResize?.();
    });
    this.loadServers();
  }

  protected loadServers(): void {
    this.serversRequest?.unsubscribe();
    this.serversLoading.set(true);
    this.serversError.set(null);
    this.serversRequest = this.api.listServers().subscribe({
      next: (list) => {
        this.serversLoading.set(false);
        this.servers.set(list.filter((s) => s.active !== false));
        this.serversLoaded.set(true);
      },
      error: () => {
        this.serversLoading.set(false);
        this.serversError.set('Não foi possível carregar a lista de servidores.');
      },
    });
  }

  protected isVisible(id: number): boolean {
    if (!this.split()) return id === this.activeTabId();
    return id === this.leftTabId() || id === this.rightTabId();
  }

  protected focusTab(id: number): void {
    if (this.activeTabId() !== id) this.activeTabId.set(id);
  }

  protected selectTab(id: number): void {
    if (!this.split()) {
      this.activeTabId.set(id);
      this.notifyVisibleResized();
      return;
    }
    if (id === this.leftTabId() || id === this.rightTabId()) {
      this.activeTabId.set(id);
      return;
    }
    if (this.activeTabId() === this.leftTabId()) {
      this.leftTabId.set(id);
    } else {
      this.rightTabId.set(id);
    }
    this.activeTabId.set(id);
    this.notifyVisibleResized();
  }

  protected addTab(): void {
    if (!this.canAddTab()) return;
    const id = ++this.nextId;
    this.tabs.update((list) => [...list, { id, state: EMPTY_STATE }]);
    if (!this.split()) {
      this.activeTabId.set(id);
    } else if (this.activeTabId() === this.leftTabId()) {
      this.leftTabId.set(id);
      this.activeTabId.set(id);
    } else {
      this.rightTabId.set(id);
      this.activeTabId.set(id);
    }
    this.notifyVisibleResized();
  }

  protected closeTab(id: number, event?: Event): void {
    event?.stopPropagation();
    const list = this.tabs();
    if (list.length <= 1) return;
    const idx = list.findIndex((t) => t.id === id);
    if (idx < 0) return;
    const remaining = list.filter((t) => t.id !== id);
    this.tabs.set(remaining);

    if (this.split()) {
      if (remaining.length < 2) {
        this.split.set(false);
        this.leftTabId.set(remaining[0].id);
        this.rightTabId.set(null);
        this.activeTabId.set(remaining[0].id);
      } else if (id === this.leftTabId()) {
        const rep = remaining.find((t) => t.id !== this.rightTabId())!;
        this.leftTabId.set(rep.id);
        if (this.activeTabId() === id) this.activeTabId.set(rep.id);
      } else if (id === this.rightTabId()) {
        const rep = remaining.find((t) => t.id !== this.leftTabId())!;
        this.rightTabId.set(rep.id);
        if (this.activeTabId() === id) this.activeTabId.set(rep.id);
      }
    } else if (this.activeTabId() === id) {
      const next = remaining[Math.min(idx, remaining.length - 1)];
      this.activeTabId.set(next.id);
    }
    this.notifyVisibleResized();
  }

  protected toggleSplit(): void {
    if (this.split()) {
      this.split.set(false);
      this.notifyVisibleResized();
      return;
    }
    const left = this.activeTabId();
    const other = this.tabs().find((t) => t.id !== left);
    let right: number;
    if (other) {
      right = other.id;
    } else {
      right = ++this.nextId;
      this.tabs.update((list) => [...list, { id: right, state: EMPTY_STATE }]);
      this.activeTabId.set(right);
    }
    this.leftTabId.set(left);
    this.rightTabId.set(right);
    this.split.set(true);
    this.notifyVisibleResized();
  }

  protected swapPanes(): void {
    const right = this.rightTabId();
    if (!this.split() || right === null) return;
    const left = this.leftTabId();
    this.leftTabId.set(right);
    this.rightTabId.set(left);
    this.notifyVisibleResized();
  }

  protected resetSplit(): void {
    this.splitRatio.set(50);
    this.notifyVisibleResized();
  }

  protected startResize(event: PointerEvent): void {
    const container = this.panesEl()?.nativeElement;
    if (!container) return;
    event.preventDefault();
    const rect = container.getBoundingClientRect();
    if (rect.width <= 0) return;

    this.stopResize?.();
    this.resizing.set(true);
    const onMove = (e: PointerEvent) => {
      const pct = ((e.clientX - rect.left) / rect.width) * 100;
      this.splitRatio.set(Math.min(MAX_SPLIT, Math.max(MIN_SPLIT, Math.round(pct))));
    };
    const cleanup = () => {
      this.resizing.set(false);
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
      window.removeEventListener('pointercancel', onUp);
      this.stopResize = undefined;
    };
    const onUp = () => {
      cleanup();
      this.notifyVisibleResized();
    };
    this.stopResize = cleanup;
    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
    window.addEventListener('pointercancel', onUp);
  }

  protected onPaneState(id: number, state: ViewerPaneState): void {
    const current = this.tabs().find((t) => t.id === id)?.state;
    if (
      current &&
      current.serverName === state.serverName &&
      current.file === state.file &&
      current.mode === state.mode &&
      current.liveActive === state.liveActive &&
      current.paused === state.paused &&
      current.connectionLost === state.connectionLost &&
      current.errorCount === state.errorCount
    ) {
      return;
    }
    this.tabs.update((list) => list.map((t) => (t.id === id ? { ...t, state } : t)));
  }

  protected tabLabel(tab: ViewerTab): string {
    const { serverName, file } = tab.state;
    if (serverName && file) return `${serverName} › ${file}`;
    return serverName ?? 'Nova aba';
  }

  protected tabTitle(tab: ViewerTab): string {
    const { serverName, file } = tab.state;
    if (serverName && file) return `${serverName} › ${file}`;
    return serverName ?? 'Nova aba — escolha um servidor';
  }

  protected onKeydown(event: KeyboardEvent): void {
    if (!event.key || !event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
    const key = event.key.toLowerCase();
    if (key !== 't' && key !== 'd') return;
    event.preventDefault();
    if (event.repeat || this.dialog.openDialogs.length > 0) return;
    if (key === 't') this.addTab();
    else this.toggleSplit();
  }

  private notifyVisibleResized(): void {
    afterNextRender(() => {
      for (const v of this.viewers()) v.resized();
    }, { injector: this.injector });
  }
}
