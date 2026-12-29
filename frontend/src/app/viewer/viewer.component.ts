import { HttpErrorResponse } from '@angular/common/http';
import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, Injector, OnInit, afterNextRender, computed, effect, inject, linkedSignal, input, output, signal, viewChild } from '@angular/core';
import { Observable, Subscription } from 'rxjs';
import { MatAutocompleteModule, MatAutocompleteTrigger } from '@angular/material/autocomplete';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelect, MatSelectModule } from '@angular/material/select';
import { ApiService } from '../core/api.service';
import { AuthService } from '../core/auth.service';
import { CATEGORY_LABEL, LogFileInfo, ServerAction, ServerCategory, ServerSummary } from '../core/models';
import { LogLinesComponent } from './log-lines.component';
import { LogToolbarComponent } from './log-toolbar.component';
import { SeverityCountersComponent } from './severity-counters.component';
import { LiveEvent, LiveStreamService } from './live-stream.service';
import { ShortcutsDialogComponent } from './shortcuts-dialog.component';
import {
  SeverityLevel,
  compilePattern,
  countBySeverity,
  filterBySeverity,
  isCurrentFile,
  matches,
  logSeverity,
  pickDefaultFile,
  todayLogName,
} from './log-format';
import { ServerCategoryFilterComponent, filterServersByCategory } from './server-category-filter.component';

export type ViewMode = 'live' | 'tail' | 'filter';

/** Resumo do estado do painel exibido na barra de abas do workspace. */
export interface ViewerPaneState {
  serverName: string | null;
  file: string | null;
  mode: ViewMode;
  liveActive: boolean;
  paused: boolean;
  connectionLost: boolean;
  errorCount: number;
}

/** Máximo de linhas mantidas em memória no modo ao vivo (as mais antigas são descartadas). */
export const MAX_LIVE_LINES = 20000;

export const MSG_UNAVAILABLE = 'Servidor indisponível: o agente pode estar fora do ar.';

const MSG_FORBIDDEN_ACTION = 'Você não tem mais permissão para esta ação.';
const MSG_SERVER_DISABLED = 'Este servidor foi desativado.';

/** Erros 503 do agente (Docker) repassados pelo backend com o código; valem para tail, busca e stream. */
const AGENT_ERRORS: Record<string, string> = {
  LOG_DRIVER_UNSUPPORTED: 'O container usa um driver de log que não permite leitura (use json-file, local ou journald).',
  NOT_A_MANAGER: 'O agente Docker não está em um nó manager do Swarm.',
  NOT_CONFIGURED: 'O agente não está configurado (token ausente).',
};

/** Mensagem do modo ao vivo por código do evento "error" do stream; os demais caem na de conexão perdida. */
const LIVE_ERRORS: Record<string, string> = {
  TOO_MANY_STREAMS: 'Limite de conexões ao vivo deste servidor atingido. Feche outras abas ao vivo ou tente mais tarde.',
  BUSY: 'Painel sobrecarregado no momento. Tente novamente em instantes.',
  NOT_FOUND: 'Arquivo não encontrado. Ele pode ter sido rotacionado.',
  FORBIDDEN_ACTION: MSG_FORBIDDEN_ACTION,
  SERVER_DISABLED: MSG_SERVER_DISABLED,
  ...AGENT_ERRORS,
};
const MSG_CONNECTION_LOST = `Conexão perdida. ${MSG_UNAVAILABLE}`;

@Component({
  selector: 'app-viewer',
  imports: [
    MatAutocompleteModule,
    MatFormFieldModule,
    MatInputModule,
    MatButtonModule,
    MatSelectModule,
    MatProgressBarModule,
    LogLinesComponent,
    LogToolbarComponent,
    SeverityCountersComponent,
    ServerCategoryFilterComponent,
    NgTemplateOutlet,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(document:keydown)': 'onKeydown($event)',
    '(document:keydown.escape)': 'onEscape($event)',
    '[class.log-expanded]': 'logExpanded()',
  },
  templateUrl: './viewer.component.html',
  styleUrl: './viewer.component.scss',
})
export class ViewerComponent implements OnInit {
  /** Quando falso (aba inativa ou outro painel focado no split), ignora atalhos globais de teclado. */
  readonly active = input(true);
  /** Quando true, usa a lista de servidores compartilhada pelo workspace em vez de consultar /api/servers por aba. */
  readonly managedServers = input(false);
  readonly externalServers = input<ServerSummary[]>([]);
  readonly externalServersLoaded = input(false);
  readonly externalServersLoading = input(false);
  readonly externalServersError = input<string | null>(null);

  readonly reloadServersRequest = output<void>();
  readonly paneStateChange = output<ViewerPaneState>();

  private readonly api = inject(ApiService);
  private readonly live = inject(LiveStreamService);
  protected readonly isAdmin = inject(AuthService).isAdmin;
  private readonly injector = inject(Injector);
  private readonly dialog = inject(MatDialog);
  private readonly logLines = viewChild(LogLinesComponent);
  private readonly serverInput = viewChild<ElementRef<HTMLInputElement>>('serverInput');
  private readonly serverTrigger = viewChild('serverTrigger', { read: MatAutocompleteTrigger });
  private readonly fileInput = viewChild<ElementRef<HTMLInputElement>>('fileInput');
  private readonly fileTrigger = viewChild('fileTrigger', { read: MatAutocompleteTrigger });
  private readonly modeSelect = viewChild<MatSelect>('modeSelect');

  protected readonly servers = signal<ServerSummary[]>([]);
  /** Vira true quando /api/servers responde; evita mostrar o estado sem acesso durante o carregamento. */
  protected readonly serversLoaded = signal(false);
  protected readonly serversLoading = signal(false);
  protected readonly serverId = signal<number | null>(null);
  protected readonly files = signal<LogFileInfo[]>([]);
  protected readonly file = signal<string | null>(null);

  protected readonly mode = signal<ViewMode>('live');
  protected readonly lineCount = signal(500);
  protected readonly text = signal('');
  protected readonly regex = signal(false);
  protected readonly from = signal('');
  protected readonly to = signal('');

  protected readonly lines = signal<string[]>([]);
  protected readonly truncated = signal(false);
  protected readonly loading = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly unavailable = signal(false);
  /** Aviso de permissão retirada; fica fora de error/connectionLost para sobreviver ao fallback de modo. */
  protected readonly notice = signal<string | null>(null);

  protected readonly paused = signal(false);
  /** Linhas recebidas enquanto o modo ao vivo está pausado. */
  protected readonly pending = signal<string[]>([]);
  protected readonly autoScroll = signal(true);
  protected readonly connectionLost = signal(false);
  /** Texto do aviso exibido com o botão Reconectar quando o stream cai ou não pode começar. */
  protected readonly connectionMessage = signal(MSG_CONNECTION_LOST);
  protected readonly msgUnavailable = MSG_UNAVAILABLE;
  protected readonly categoryLabel = CATEGORY_LABEL;

  protected readonly activeCategories = signal<ReadonlySet<ServerCategory>>(new Set());
  protected readonly filteredServers = computed(() =>
    filterServersByCategory(this.servers(), this.activeCategories()),
  );
  /** Texto digitado no campo de servidor; null fora da busca (o campo mostra o servidor aberto). */
  protected readonly serverQuery = signal<string | null>(null);
  protected readonly searchedServers = computed(() => {
    const term = normalize((this.serverQuery() ?? '').trim());
    const list = this.filteredServers();
    return term ? list.filter((s) => normalize(s.name).includes(term)) : list;
  });
  /** Texto digitado no campo de arquivo/container; null fora da busca. */
  protected readonly fileQuery = signal<string | null>(null);
  protected readonly searchedFiles = computed(() => {
    const term = normalize((this.fileQuery() ?? '').trim());
    return term ? this.files().filter((f) => normalize(f.name).includes(term)) : this.files();
  });
  protected readonly serverName = (id: number | null): string => this.servers().find((s) => s.id === id)?.name ?? '';
  protected readonly server = computed(() => this.servers().find((s) => s.id === this.serverId()) ?? null);
  /** Dica do campo Servidor: o tipo do servidor só aparece aqui. */
  protected readonly serverTitle = computed(() => {
    const s = this.server();
    if (!s) return 'Buscar servidor (Alt+S)';
    const type = s.type === 'DOCKER' ? 'Docker' : s.tomcatVersion ? `Tomcat ${s.tomcatVersion}` : null;
    return [s.name, s.status === 'ONLINE' ? 'Online' : 'Offline', type].filter(Boolean).join(' · ') + ' (Alt+S)';
  });
  protected readonly serverGroups = computed(() => {
    const list = this.searchedServers();
    return [
      { label: 'Tomcat', servers: list.filter((s) => s.type !== 'DOCKER') },
      { label: 'Docker', servers: list.filter((s) => s.type === 'DOCKER') },
    ].filter((g) => g.servers.length > 0);
  });
  protected readonly serverEmptyMessage = computed(() =>
    this.isAdmin() ? 'Nenhum servidor cadastrado.' : 'Nenhum servidor disponível.',
  );
  protected readonly can = computed(() => new Set<ServerAction>(this.server()?.actions ?? []));
  protected readonly controlsDisabled = computed(
    () => this.server() === null || this.unavailable() || this.server()?.status === 'OFFLINE',
  );
  protected readonly downloadHref = computed(() => {
    const id = this.serverId();
    const f = this.file();
    return id !== null && f ? this.api.downloadUrl(id, f) : null;
  });
  /** Termo destacado na lista (modos filtro e ao vivo). */
  protected readonly highlightTerm = computed(() => (this.mode() === 'tail' ? '' : this.text()));
  private readonly livePattern = computed(() => compilePattern(this.text(), this.regex()));
  private readonly highlightPattern = computed(() => compilePattern(this.highlightTerm(), this.regex()));

  /** Severidades selecionadas na faixa superior: filtram as linhas e são o alvo do F3; vazio mostra todas. */
  protected readonly activeSeverities = signal<ReadonlySet<SeverityLevel>>(new Set());

  /** Texto que filtra na tela, só no modo ao vivo; nos demais modos a lista já vem filtrada do agente. */
  private readonly screenPattern = computed(() => (this.mode() === 'live' ? this.livePattern() : null));

  /** Linhas que passam no texto, antes do filtro por severidade. */
  private readonly textLines = computed(() => {
    const pattern = this.screenPattern();
    return pattern ? this.lines().filter((l) => pattern.test(l)) : this.lines();
  });

  /** Linhas exibidas, após os filtros de texto e de severidade. */
  protected readonly visibleLines = computed(() => {
    const active = this.activeSeverities();
    if (active.size === 0) return this.textLines();
    const pattern = this.screenPattern();
    return filterBySeverity(this.lines(), active, (l) => !pattern || pattern.test(l));
  });

  /** Contagem por severidade, sem considerar o filtro por severidade (senão os outros níveis zerariam). */
  protected readonly severityCounts = computed(() => countBySeverity(this.textLines()));

  /** Índices em `visibleLines()` elegíveis para navegação com F3 / Shift+F3 (matches da busca ou severidades selecionadas); vazio sem filtro. */
  protected readonly occurrenceIndices = computed<number[]>(() => {
    const lines = this.visibleLines();
    const term = this.highlightTerm();
    if (term) {
      const pattern = this.highlightPattern();
      if (!pattern) return [];
      const out: number[] = [];
      for (let i = 0; i < lines.length; i++) {
        if (pattern.test(lines[i])) out.push(i);
      }
      return out;
    }
    const active = this.activeSeverities();
    if (active.size === 0) return [];
    const out: number[] = [];
    for (let i = 0; i < lines.length; i++) {
      const sev = logSeverity(lines[i]);
      if (sev !== null && active.has(sev)) out.push(i);
    }
    return out;
  });

  /** Posição selecionada dentro de `occurrenceIndices()`; zera ao mudar contexto/filtro. */
  private readonly selectedHit = linkedSignal<unknown, number | null>({
    source: () => [
      this.serverId(),
      this.file(),
      this.mode(),
      this.highlightTerm(),
      this.regex(),
      this.activeSeverities(),
    ],
    computation: () => null,
  });

  protected readonly activeOccurrencePos = computed(() => {
    const pos = this.selectedHit();
    const total = this.occurrenceIndices().length;
    return pos !== null && pos < total ? pos : null;
  });

  /** Índice da linha atualmente destacada pela navegação F3 / Shift+F3. */
  protected readonly activeLineIndex = computed(() => {
    const pos = this.activeOccurrencePos();
    return pos === null ? null : this.occurrenceIndices()[pos];
  });

  /** Rótulo contextual da navegação (erros, avisos, infos ou ocorrências da busca). */
  protected readonly occurrenceKind = computed<{ singular: string; plural: string }>(() => {
    if (this.highlightTerm()) return { singular: 'ocorrência', plural: 'ocorrências' };
    const active = this.activeSeverities();
    if (active.size === 1 && active.has('ERROR')) return { singular: 'erro', plural: 'erros' };
    if (active.size === 1 && active.has('WARN')) return { singular: 'aviso', plural: 'avisos' };
    if (active.size === 1 && active.has('INFO')) return { singular: 'info', plural: 'infos' };
    return { singular: 'ocorrência', plural: 'ocorrências' };
  });

  protected readonly occurrenceTotalLabel = computed(() => {
    const total = this.occurrenceIndices().length;
    const kind = this.occurrenceKind();
    const unit = total === 1 ? kind.singular : kind.plural;
    return `${total.toLocaleString('pt-BR')} ${unit}`;
  });

  protected toggleSeverity(level: SeverityLevel): void {
    const next = new Set(this.activeSeverities());
    if (!next.delete(level)) next.add(level);
    this.activeSeverities.set(next);
  }

  protected clearSeverities(): void {
    this.activeSeverities.set(new Set());
  }

  protected nextOccurrence(): void {
    const hits = this.occurrenceIndices();
    if (hits.length === 0) return;
    const current = this.activeOccurrencePos();
    const next = current === null || current >= hits.length - 1 ? 0 : current + 1;
    this.jumpToOccurrence(next);
  }

  protected prevOccurrence(): void {
    const hits = this.occurrenceIndices();
    if (hits.length === 0) return;
    const current = this.activeOccurrencePos();
    const prev = current === null || current <= 0 ? hits.length - 1 : current - 1;
    this.jumpToOccurrence(prev);
  }

  /** Vai diretamente para a ocorrência informada pelo usuário (base 1). */
  protected goToOccurrence(oneBased: number): void {
    const hits = this.occurrenceIndices();
    if (hits.length === 0) return;
    const clamped = Math.min(Math.max(1, Math.trunc(oneBased)), hits.length);
    this.jumpToOccurrence(clamped - 1);
  }

  private jumpToOccurrence(pos: number): void {
    const lineIndex = this.occurrenceIndices()[pos];
    if (lineIndex === undefined) return;
    this.selectedHit.set(pos);
    if (this.mode() === 'live') this.autoScroll.set(false);
    this.logLines()?.scrollToIndex(lineIndex);
  }

  /** Telas estreitas: filtros abrem como folha inferior. */
  protected readonly filtersOpen = signal(false);

  /** Área do log ocupando toda a altura da janela, sem o menu superior e a barra de ferramentas. */
  protected readonly logExpanded = signal(false);

  /** Recalcula o viewport virtual quando o painel muda de visibilidade ou largura (abas / split view). */
  resized(): void {
    this.logLines()?.resized();
  }

  protected setLogExpanded(v: boolean): void {
    if (v === this.logExpanded()) return;
    this.logExpanded.set(v);
    afterNextRender(() => this.logLines()?.resized(), { injector: this.injector });
  }

  protected onEscape(event: Event): void {
    // o Esc que fechou um modal ou menu não restaura também o log
    if (event.defaultPrevented) return;
    if (!this.active() && !this.logExpanded()) return;
    this.closeSheets();
    this.setLogExpanded(false);
  }

  /** Teclas de atalho; a lista mostrada ao usuário fica em ShortcutsDialogComponent. */
  protected onKeydown(event: KeyboardEvent): void {
    if (!this.active()) return;
    const action = this.shortcutFor(event);
    if (!action) return;
    // evita a ajuda e os menus do navegador, mesmo quando o atalho não se aplica no momento
    event.preventDefault();
    if (event.repeat || this.dialog.openDialogs.length > 0) return;
    action();
  }

  private shortcutFor(event: KeyboardEvent): (() => void) | null {
    // o preenchimento automático do navegador dispara keydown sem key; AltGr chega como Ctrl+Alt
    if (!event.key || event.ctrlKey || event.metaKey) return null;
    if (event.key === 'F3' && !event.altKey) {
      return event.shiftKey ? () => this.prevOccurrence() : () => this.nextOccurrence();
    }
    if (event.shiftKey) return null;
    if (event.key === 'F1' && !event.altKey) return () => this.openShortcuts();
    if (!event.altKey) return null;
    switch (event.key.toLowerCase()) {
      case 's':
        return () => this.openCombo('server');
      case 'a':
      case 'c':
        return () => this.openCombo('file');
      case 'm':
        return () => {
          this.closeCombos();
          this.setLogExpanded(!this.logExpanded());
        };
      default:
        return null;
    }
  }

  protected openShortcuts(): void {
    this.closeCombos();
    this.dialog.open(ShortcutsDialogComponent, { width: '480px', maxWidth: '95vw' });
  }

  private closeCombos(): void {
    this.serverTrigger()?.closePanel();
    this.fileTrigger()?.closePanel();
    this.modeSelect()?.close();
  }

  /** Foca o campo e abre a lista; com o log expandido, restaura a tela antes, pois os campos estão ocultos. */
  private openCombo(combo: 'server' | 'file'): void {
    if (combo === 'file' && this.controlsDisabled()) return;
    this.closeCombos();
    const open = () => {
      const input = (combo === 'server' ? this.serverInput() : this.fileInput())?.nativeElement;
      input?.focus();
      input?.select();
      (combo === 'server' ? this.serverTrigger() : this.fileTrigger())?.openPanel();
    };
    if (this.logExpanded()) {
      this.setLogExpanded(false);
      afterNextRender(open, { injector: this.injector });
    } else {
      open();
    }
  }

  /** Tira o foco do campo após a escolha; adiado porque o autocomplete devolve o foco a ele logo depois de optionSelected. */
  protected releaseFocus(input?: HTMLInputElement): void {
    queueMicrotask(() => input?.blur());
  }

  /**
   * Enter sem item destacado fecha a lista e sai do campo (o autocomplete ignora a tecla nesse caso).
   * Com busca sem resultado a lista continua aberta, para corrigir o texto.
   */
  protected leaveCombo(input: HTMLInputElement, trigger: MatAutocompleteTrigger, query: string | null): void {
    if (trigger.activeOption || query?.trim()) return;
    trigger.closePanel();
    this.releaseFocus(input);
  }

  /** Quantos campos do filtro estão preenchidos (contador do botão "Filtros" no celular). */
  protected readonly activeFilters = computed(() => [this.text(), this.from(), this.to()].filter((v) => v !== '').length);

  /** True enquanto o botão "Recarregar lista" aguarda a resposta. */
  protected readonly reloadingFiles = signal(false);

  private request?: Subscription;
  /** Recarga da lista de arquivos: separada de request para não cancelar a leitura em andamento. */
  private filesRequest?: Subscription;
  private stream?: Subscription;

  constructor() {
    effect(() => {
      if (!this.managedServers()) return;
      this.servers.set(this.externalServers());
      this.serversLoaded.set(this.externalServersLoaded());
      this.serversLoading.set(this.externalServersLoading());
      const extErr = this.externalServersError();
      if (extErr) this.error.set(extErr);
      if (this.server() && !this.modeAllowed(this.mode())) this.setMode('tail');
    });
    effect(() => {
      this.paneStateChange.emit({
        serverName: this.server()?.name ?? null,
        file: this.file(),
        mode: this.mode(),
        liveActive: this.mode() === 'live' && this.server() !== null && this.file() !== null && !this.controlsDisabled(),
        paused: this.paused(),
        connectionLost: this.connectionLost(),
        errorCount: this.severityCounts().ERROR,
      });
    });
    inject(DestroyRef).onDestroy(() => {
      this.request?.unsubscribe();
      this.filesRequest?.unsubscribe();
      this.closeStream();
    });
  }

  ngOnInit(): void {
    if (!this.managedServers()) this.loadServers();
  }

  protected loadServers(): void {
    if (this.managedServers()) {
      this.reloadServersRequest.emit();
      return;
    }
    this.serversLoading.set(true);
    this.api.listServers().subscribe({
      next: (list) => {
        this.serversLoading.set(false);
        // servidor desativado só chega para o admin, que o gerencia na administração; aqui ele não aparece
        this.servers.set(list.filter((s) => s.active !== false));
        this.serversLoaded.set(true);
        // as ações podem ter mudado: se o modo atual deixou de valer, volta para "Últimas linhas"
        if (this.server() && !this.modeAllowed(this.mode())) this.setMode('tail');
      },
      error: () => {
        this.serversLoading.set(false);
        this.error.set('Não foi possível carregar a lista de servidores.');
      },
    });
  }

  protected closeSheets(): void {
    this.filtersOpen.set(false);
  }

  /** Busca com o filtro atual e fecha a folha de filtros (telas estreitas). */
  protected applyFilter(): void {
    this.filtersOpen.set(false);
    this.refresh();
  }

  /** Escolha na lista; reescolher o servidor já aberto não recarrega nada. */
  protected pickServer(id: number): void {
    this.serverQuery.set(null);
    this.releaseFocus(this.serverInput()?.nativeElement);
    if (id !== this.serverId()) this.selectServer(id);
  }

  protected selectServer(id: number): void {
    this.cancel();
    this.closeStream();
    this.filesRequest?.unsubscribe();
    this.reloadingFiles.set(false);
    this.serverId.set(id);
    this.notice.set(null);
    this.files.set([]);
    this.file.set(null);
    this.lines.set([]);
    this.truncated.set(false);
    this.error.set(null);
    this.unavailable.set(false);
    this.fallbackMode();

    if (this.server()?.status === 'OFFLINE') {
      this.unavailable.set(true);
      return;
    }
    this.run(this.api.listFiles(id), (list) => {
      this.files.set(list);
      const chosen = pickDefaultFile(list, todayLogName());
      if (chosen) this.selectFile(chosen);
    });
  }

  /**
   * Busca de novo a lista de arquivos/containers do servidor. O arquivo aberto continua como está
   * (sem nova leitura nem reconexão); se ele sumiu ou nada estava aberto, abre o padrão da lista nova.
   */
  protected reloadFiles(): void {
    const id = this.serverId();
    if (id === null || this.controlsDisabled()) return;
    this.filesRequest?.unsubscribe();
    this.reloadingFiles.set(true);
    this.filesRequest = this.api.listFiles(id).subscribe({
      next: (list) => {
        this.reloadingFiles.set(false);
        if (this.serverId() !== id) return;
        this.files.set(list);
        const current = this.file();
        if (current && list.some((f) => f.name === current)) return;
        const chosen = pickDefaultFile(list, todayLogName());
        if (chosen) this.selectFile(chosen);
      },
      error: (err: unknown) => {
        this.reloadingFiles.set(false);
        this.handleError(err);
      },
    });
  }

  /** Escolha na lista; reescolher o arquivo já aberto não recarrega nada. */
  protected pickFile(name: string): void {
    this.fileQuery.set(null);
    this.releaseFocus(this.fileInput()?.nativeElement);
    if (name !== this.file()) this.selectFile(name);
  }

  protected selectFile(name: string): void {
    this.cancel();
    this.closeStream();
    this.file.set(name);
    this.notice.set(null);
    this.lines.set([]);
    this.truncated.set(false);
    // ao vivo só faz sentido no arquivo atual; um datado antigo abre em "Últimas linhas"
    this.fallbackMode();
    if (this.mode() === 'live' && !isCurrentFile(name, this.files())) this.mode.set('tail');
    if (this.mode() === 'live') this.startLive();
    else if (this.mode() === 'tail') this.refresh();
  }

  private modeAllowed(mode: ViewMode): boolean {
    const can = this.can();
    return mode === 'live' ? can.has('STREAM') : mode === 'filter' ? can.has('SEARCH') : true;
  }

  /** Se o modo atual não é permitido para o servidor, cai em "Últimas linhas" antes de qualquer requisição. */
  private fallbackMode(): void {
    if (!this.modeAllowed(this.mode())) this.mode.set('tail');
  }

  protected setMode(mode: ViewMode): void {
    if (!this.modeAllowed(mode)) return;
    this.cancel();
    this.closeStream();
    this.mode.set(mode);
    this.lines.set([]);
    this.truncated.set(false);
    this.error.set(null);
    if (mode === 'live') this.startLive();
    else if (mode === 'tail') this.refresh();
  }

  protected togglePause(): void {
    if (this.paused()) {
      this.paused.set(false);
      const buffered = this.pending();
      this.pending.set([]);
      this.lines.update((l) => capLines([...l, ...buffered]));
    } else {
      this.paused.set(true);
    }
  }

  protected goToEnd(): void {
    this.autoScroll.set(true);
    this.logLines()?.scrollToEnd();
  }

  /** Reconecta após queda: busca o fim do arquivo de novo e abre outro stream. */
  protected reconnect(): void {
    this.startLive();
  }

  /** Busca de novo: últimas N linhas ou o filtro, conforme o modo. */
  protected refresh(): void {
    const id = this.serverId();
    const f = this.file();
    if (id === null || !f || this.controlsDisabled()) return;

    if (this.mode() === 'tail') {
      this.run(this.api.tail(id, f, this.lineCount()), (r) => {
        this.selectedHit.set(null);
        this.lines.set(r.lines);
        this.truncated.set(false);
      });
    } else if (this.mode() === 'filter') {
      const q = { text: this.text(), regex: this.regex(), from: this.from(), to: this.to() };
      this.run(this.api.search(id, f, q), (r) => {
        this.selectedHit.set(null);
        this.lines.set(r.entries.flatMap((e) => e.text.split('\n')));
        this.truncated.set(r.truncated);
      });
    }
  }

  protected inputValue(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected setLineCount(raw: string): void {
    const n = Math.trunc(Number(raw));
    this.lineCount.set(Number.isFinite(n) && n > 0 ? Math.min(n, 10000) : 500);
  }

  /** Modo ao vivo: carrega as últimas 500 linhas e só então conecta o stream. */
  private startLive(): void {
    const id = this.serverId();
    const f = this.file();
    if (id === null || !f || this.controlsDisabled()) return;
    this.closeStream();
    this.run(this.api.tail(id, f, 500), (r) => {
      if (this.mode() !== 'live' || this.file() !== f || this.serverId() !== id) return;
      this.lines.set(capLines(r.lines));
      this.truncated.set(false);
      this.connect(id, f);
    });
  }

  private connect(id: number, file: string): void {
    this.closeStream(true);
    this.stream = this.live.connect(id, file).subscribe((ev) => this.onLive(ev));
  }

  private onLive(ev: LiveEvent): void {
    switch (ev.type) {
      case 'lines':
        this.append(ev.lines);
        break;
      case 'reset':
        this.append(['— arquivo reiniciado —']);
        break;
      case 'rotated': {
        const id = this.serverId();
        this.file.set(ev.file);
        if (!this.files().some((f) => f.name === ev.file)) {
          this.files.update((l) => [{ name: ev.file, size: 0, lastModified: Date.now() }, ...l]);
        }
        this.append([`— novo arquivo: ${ev.file} —`]);
        // o agente começa a seguir o arquivo novo no fim: busca o tail antes de abrir o stream
        this.closeStream(true);
        if (id !== null) {
          this.run(this.api.tail(id, ev.file, 500), (r) => {
            if (this.mode() !== 'live' || this.file() !== ev.file || this.serverId() !== id) return;
            this.append(r.lines);
            this.connect(id, ev.file);
          });
        }
        break;
      }
      case 'down':
        if (ev.reason === 'FORBIDDEN_ACTION') {
          this.notice.set(LIVE_ERRORS['FORBIDDEN_ACTION']);
          this.loadServers();
          break;
        }
        this.connectionMessage.set((ev.reason && LIVE_ERRORS[ev.reason]) || MSG_CONNECTION_LOST);
        this.connectionLost.set(true);
        // o servidor pode ter saído do acesso do usuário ou sido desativado: atualiza a lista
        if (ev.reason === 'NOT_FOUND' || ev.reason === 'SERVER_DISABLED') this.loadServers();
        break;
    }
  }

  private append(more: string[]): void {
    if (!this.paused()) {
      this.lines.update((l) => capLines([...l, ...more]));
      return;
    }
    // pausado: lines + pending nunca passa de MAX_LIVE_LINES (descarta as mais antigas)
    const pending = capLines([...this.pending(), ...more]);
    this.pending.set(pending);
    const room = MAX_LIVE_LINES - pending.length;
    if (this.lines().length > room) this.lines.update((l) => l.slice(l.length - room));
  }

  /** Fecha o stream (se houver) e zera o estado do modo ao vivo. */
  private closeStream(keepView = false): void {
    this.stream?.unsubscribe();
    this.stream = undefined;
    this.connectionLost.set(false);
    if (keepView) return;
    this.paused.set(false);
    this.pending.set([]);
    this.autoScroll.set(true);
  }

  private run<T>(call: Observable<T>, onOk: (value: T) => void): void {
    this.cancel();
    this.loading.set(true);
    this.error.set(null);
    this.request = call.subscribe({
      next: (v) => {
        this.loading.set(false);
        onOk(v);
      },
      error: (err: unknown) => {
        this.loading.set(false);
        this.handleError(err);
      },
    });
  }

  private cancel(): void {
    this.request?.unsubscribe();
    this.request = undefined;
    this.loading.set(false);
  }

  private handleError(err: unknown): void {
    if (!(err instanceof HttpErrorResponse)) {
      this.error.set('Erro inesperado.');
      return;
    }
    switch (err.status) {
      case 502:
      case 0:
        this.unavailable.set(true);
        this.error.set(MSG_UNAVAILABLE);
        break;
      case 400:
        this.error.set(`Filtro inválido: ${err.error?.message ?? 'verifique os campos'}`);
        break;
      case 403:
        if (err.error?.error === 'FORBIDDEN_ACTION') {
          this.notice.set(MSG_FORBIDDEN_ACTION);
          this.loadServers();
        } else {
          this.error.set(`Erro ao consultar o log (HTTP ${err.status}).`);
        }
        break;
      case 404:
        this.error.set('Arquivo não encontrado. Ele pode ter sido rotacionado.');
        // se foi o servidor que saiu do acesso do usuário, ele deve sumir da lista
        this.loadServers();
        break;
      case 409:
        // só o admin recebe 409 (servidor desativado); para os demais o servidor some com 404
        this.error.set(MSG_SERVER_DISABLED);
        this.loadServers();
        break;
      case 503: {
        const code = err.error?.error;
        this.error.set((typeof code === 'string' && AGENT_ERRORS[code]) || 'Servidor ocupado. Tente novamente em instantes.');
        break;
      }
      case 429:
        this.error.set('Servidor ocupado. Tente novamente em instantes.');
        break;
      default:
        this.error.set(`Erro ao consultar o log (HTTP ${err.status}).`);
    }
  }
}

/** Ignora maiúsculas e acentos na busca. */
function normalize(text: string): string {
  return text
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase();
}

function capLines(lines: string[]): string[] {
  return lines.length > MAX_LIVE_LINES ? lines.slice(lines.length - MAX_LIVE_LINES) : lines;
}
