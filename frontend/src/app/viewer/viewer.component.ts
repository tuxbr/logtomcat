import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { Observable, Subscription } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelectModule } from '@angular/material/select';
import { ApiService } from '../core/api.service';
import { LogFileInfo, ServerSummary } from '../core/models';
import { LogLinesComponent } from './log-lines.component';
import { pickDefaultFile, todayLogName } from './log-format';

export type ViewMode = 'live' | 'tail' | 'filter';

export const MSG_UNAVAILABLE = 'Servidor indisponível: o Tomcat pode estar fora do ar.';

@Component({
  selector: 'app-viewer',
  imports: [
    MatSelectModule,
    MatFormFieldModule,
    MatInputModule,
    MatButtonModule,
    MatButtonToggleModule,
    MatCheckboxModule,
    MatProgressBarModule,
    LogLinesComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './viewer.component.html',
  styleUrl: './viewer.component.scss',
})
export class ViewerComponent {
  private readonly api = inject(ApiService);

  protected readonly servers = signal<ServerSummary[]>([]);
  protected readonly serverId = signal<number | null>(null);
  protected readonly files = signal<LogFileInfo[]>([]);
  protected readonly file = signal<string | null>(null);

  protected readonly mode = signal<ViewMode>('tail');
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

  protected readonly server = computed(() => this.servers().find((s) => s.id === this.serverId()) ?? null);
  protected readonly controlsDisabled = computed(
    () => this.server() === null || this.unavailable() || this.server()?.status === 'OFFLINE',
  );
  protected readonly downloadHref = computed(() => {
    const id = this.serverId();
    const f = this.file();
    return id !== null && f ? this.api.downloadUrl(id, f) : null;
  });
  /** Termo destacado na lista: só faz sentido no modo filtro. */
  protected readonly highlightTerm = computed(() => (this.mode() === 'filter' ? this.text() : ''));

  private request?: Subscription;

  constructor() {
    inject(DestroyRef).onDestroy(() => this.request?.unsubscribe());
    this.loadServers();
  }

  protected loadServers(): void {
    this.api.listServers().subscribe({
      next: (list) => this.servers.set(list),
      error: () => this.error.set('Não foi possível carregar a lista de servidores.'),
    });
  }

  protected selectServer(id: number): void {
    this.cancel();
    this.serverId.set(id);
    this.files.set([]);
    this.file.set(null);
    this.lines.set([]);
    this.truncated.set(false);
    this.error.set(null);
    this.unavailable.set(false);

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

  protected selectFile(name: string): void {
    this.file.set(name);
    this.lines.set([]);
    this.truncated.set(false);
    if (this.mode() === 'tail') this.refresh();
  }

  protected setMode(mode: ViewMode): void {
    this.mode.set(mode);
    this.lines.set([]);
    this.truncated.set(false);
    this.error.set(null);
    if (mode === 'tail') this.refresh();
  }

  /** Busca de novo: últimas N linhas ou o filtro, conforme o modo. */
  protected refresh(): void {
    const id = this.serverId();
    const f = this.file();
    if (id === null || !f || this.controlsDisabled()) return;

    if (this.mode() === 'tail') {
      this.run(this.api.tail(id, f, this.lineCount()), (r) => {
        this.lines.set(r.lines);
        this.truncated.set(false);
      });
    } else if (this.mode() === 'filter') {
      const q = { text: this.text(), regex: this.regex(), from: this.from(), to: this.to() };
      this.run(this.api.search(id, f, q), (r) => {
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
      case 404:
        this.error.set('Arquivo não encontrado. Ele pode ter sido rotacionado.');
        break;
      case 429:
      case 503:
        this.error.set('Servidor ocupado. Tente novamente em instantes.');
        break;
      default:
        this.error.set(`Erro ao consultar o log (HTTP ${err.status}).`);
    }
  }
}
