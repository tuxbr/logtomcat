import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatMenuModule } from '@angular/material/menu';
import { MatSelectModule } from '@angular/material/select';
import { MatSnackBar } from '@angular/material/snack-bar';
import { MatTableModule } from '@angular/material/table';
import { ApiService } from '../core/api.service';
import { CONFIRM } from '../core/dialogs';
import {
  AccessGroup,
  CATEGORIES,
  CATEGORY_LABEL,
  ServerCategory,
  ServerGroupRef,
  ServerSummary,
  ServerType,
} from '../core/models';
import { adminErrorMessage } from './admin-errors';
import { ServerDialogComponent, ServerDialogData } from './server-dialog.component';

@Component({
  selector: 'app-servers',
  imports: [
    MatTableModule,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    MatMenuModule,
  ],
  host: { class: 'page' },
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="page-head">
      <div>
        <h1 class="page-title">Servidores</h1>
        <p class="page-lede">Cada servidor é um Tomcat ou um host Docker com o agente instalado. Use Testar conexão no formulário, antes de salvar, ou no menu de ações da lista.</p>
      </div>
      <button mat-flat-button type="button" (click)="startNew()">Novo servidor</button>
    </header>

    @if (message(); as msg) {
      <p class="msg" role="alert">{{ msg }}</p>
    }

    <div class="surface">
    <section class="filters lt-compact" aria-label="Filtros">
      <mat-form-field appearance="outline" subscriptSizing="dynamic" class="search">
        <mat-label>Buscar</mat-label>
        <input matInput type="search" placeholder="Nome ou URL" [value]="query()" (input)="query.set(val($event))" />
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic" class="filter-select">
        <mat-label>Status</mat-label>
        <mat-select [value]="statusFilter()" (selectionChange)="statusFilter.set($event.value)">
          <mat-option [value]="null">Todos</mat-option>
          <mat-option value="ONLINE">Online</mat-option>
          <mat-option value="OFFLINE">Offline</mat-option>
          <mat-option value="DISABLED">Desativado</mat-option>
        </mat-select>
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic" class="filter-select">
        <mat-label>Tipo</mat-label>
        <mat-select [value]="typeFilter()" (selectionChange)="typeFilter.set($event.value)">
          <mat-option [value]="null">Todos</mat-option>
          <mat-option value="TOMCAT">Tomcat</mat-option>
          <mat-option value="DOCKER">Docker</mat-option>
        </mat-select>
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic" class="filter-select category-select">
        <mat-label>Categoria</mat-label>
        <mat-select [value]="categoryFilter()" (selectionChange)="categoryFilter.set($event.value)">
          <mat-option [value]="null">Todas</mat-option>
          @for (c of categories; track c) {
            <mat-option [value]="c">{{ categoryLabel[c] }}</mat-option>
          }
          <mat-option value="NONE">Sem categoria</mat-option>
        </mat-select>
      </mat-form-field>
      @if (hasFilters()) {
        <button mat-button type="button" (click)="clearFilters()">Limpar</button>
      }
    </section>

    <table mat-table [dataSource]="filteredServers()">
      <ng-container matColumnDef="status">
        <th mat-header-cell *matHeaderCellDef>Status</th>
        <td mat-cell *matCellDef="let s">
          <span class="dot" [class.online]="s.status === 'ONLINE'"></span>
          {{ statusLabel(s) }}
        </td>
      </ng-container>
      <ng-container matColumnDef="name">
        <th mat-header-cell *matHeaderCellDef>Nome</th>
        <td mat-cell *matCellDef="let s">{{ s.name }}</td>
      </ng-container>
      <ng-container matColumnDef="category">
        <th mat-header-cell *matHeaderCellDef>Categoria</th>
        <td mat-cell *matCellDef="let s">
          @if (s.category) {
            <span class="cat-tag" [attr.data-cat]="s.category">{{ label(s.category) }}</span>
          } @else {
            <span class="muted">—</span>
          }
        </td>
      </ng-container>
      <ng-container matColumnDef="baseUrl">
        <th mat-header-cell *matHeaderCellDef>URL</th>
        <td mat-cell *matCellDef="let s">{{ s.baseUrl }}</td>
      </ng-container>
      <ng-container matColumnDef="type">
        <th mat-header-cell *matHeaderCellDef>Tipo</th>
        <td mat-cell *matCellDef="let s">{{ s.type === 'DOCKER' ? 'Docker' : 'Tomcat' }}</td>
      </ng-container>
      <ng-container matColumnDef="tomcatVersion">
        <th mat-header-cell *matHeaderCellDef>Tomcat</th>
        <td mat-cell *matCellDef="let s">
          @if (s.tomcatVersion) {
            {{ s.tomcatVersion }}
          } @else {
            <span class="muted">—</span>
          }
        </td>
      </ng-container>
      <ng-container matColumnDef="groups">
        <th mat-header-cell *matHeaderCellDef>Grupos</th>
        <td mat-cell *matCellDef="let s">{{ s.groups?.length ?? 0 }}
          @for (g of partialGroups(s); track g.id) {
            <div class="parcial">{{ g.name }} (oculta containers)</div>
          }
        </td>
      </ng-container>
      <ng-container matColumnDef="actions">
        <th mat-header-cell *matHeaderCellDef></th>
        <td mat-cell *matCellDef="let s" class="actions">
          <button
            mat-icon-button
            type="button"
            class="more"
            [matMenuTriggerFor]="actionsMenu"
            [matMenuTriggerData]="{ s: s }"
            [attr.aria-label]="'Ações do servidor ' + s.name"
          >
            <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><circle cx="12" cy="5" r="2" /><circle cx="12" cy="12" r="2" /><circle cx="12" cy="19" r="2" /></svg>
          </button>
        </td>
      </ng-container>
      <tr mat-header-row *matHeaderRowDef="columns"></tr>
      <tr mat-row *matRowDef="let row; columns: columns" [class.inativo]="row.active === false"></tr>
      <tr class="empty-row" *matNoDataRow>
        <td class="empty-cell" [attr.colspan]="columns.length">
          {{ servers().length === 0 ? 'Nenhum servidor cadastrado.' : 'Nenhum servidor encontrado.' }}
        </td>
      </tr>
    </table>
    </div>

    <mat-menu #actionsMenu="matMenu" xPosition="before">
      <ng-template matMenuContent let-s="s">
        <button mat-menu-item type="button" (click)="test(s)">Testar conexão</button>
        <button mat-menu-item type="button" (click)="startEdit(s)">Editar</button>
        <button mat-menu-item type="button" (click)="toggleActive(s)">{{ s.active === false ? 'Ativar' : 'Desativar' }}</button>
        <button mat-menu-item type="button" class="danger" (click)="remove(s)">Excluir</button>
      </ng-template>
    </mat-menu>
  `,
  styles: `
    header { display: flex; align-items: center; justify-content: space-between; }
    .filters { --ctl-h: 40px; display: flex; flex-wrap: wrap; align-items: center; gap: 12px; padding: 16px; border-bottom: 1px solid var(--lt-line); }
    .search { width: 300px; max-width: 100%; }
    .filter-select { width: 160px; }
    .category-select { width: 190px; }
    .empty-cell { padding: 20px 16px; color: var(--lt-ink-soft); }
    .muted { color: var(--lt-ink-soft); }
    .msg { background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); padding: 6px 10px; border-radius: 4px; }
    .dot { display: inline-block; width: 9px; height: 9px; border-radius: 50%; margin-right: 6px; background: #9e9e9e; }
    .dot.online { background: light-dark(#2e7d32, var(--lt-online)); }
    .parcial { font-size: 12px; color: var(--mat-sys-on-surface-variant); }
    .muted { color: var(--lt-ink-soft); }
    .actions { white-space: nowrap; text-align: right; width: 56px; }
    .more svg { fill: currentColor; }
    .danger { color: var(--mat-sys-error); }
    tr.inativo td:not(.actions) { color: var(--mat-sys-on-surface-variant); }
  `,
})
export class ServersComponent {
  private readonly api = inject(ApiService);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(CONFIRM);
  private readonly snack = inject(MatSnackBar);

  protected readonly columns = ['status', 'name', 'category', 'baseUrl', 'type', 'tomcatVersion', 'groups', 'actions'];
  protected readonly categories = CATEGORIES;
  protected readonly categoryLabel = CATEGORY_LABEL;
  protected readonly servers = signal<ServerSummary[]>([]);
  protected readonly query = signal('');
  protected readonly statusFilter = signal<ServerSummary['status'] | null>(null);
  protected readonly typeFilter = signal<ServerType | null>(null);
  protected readonly categoryFilter = signal<ServerCategory | 'NONE' | null>(null);
  protected readonly hasFilters = computed(
    () =>
      this.query().trim() !== '' ||
      this.statusFilter() !== null ||
      this.typeFilter() !== null ||
      this.categoryFilter() !== null,
  );
  protected readonly filteredServers = computed(() => {
    const q = this.query().trim().toLocaleLowerCase('pt-BR');
    const status = this.statusFilter();
    const type = this.typeFilter();
    const category = this.categoryFilter();
    return this.servers().filter((s) => {
      if (status !== null && s.status !== status) return false;
      if (type !== null && s.type !== type) return false;
      if (category === 'NONE' && s.category != null) return false;
      if (category !== null && category !== 'NONE' && s.category !== category) return false;
      if (!q) return true;
      return s.name.toLocaleLowerCase('pt-BR').includes(q) || s.baseUrl.toLocaleLowerCase('pt-BR').includes(q);
    });
  });
  protected readonly allGroups = signal<AccessGroup[]>([]);
  protected readonly message = signal<string | null>(null);

  constructor() {
    this.load();
    this.api.listGroups().subscribe({
      next: (l) => this.allGroups.set(l),
      error: () => this.message.set('Não foi possível carregar os grupos.'),
    });
  }

  protected val(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected clearFilters(): void {
    this.query.set('');
    this.statusFilter.set(null);
    this.typeFilter.set(null);
    this.categoryFilter.set(null);
  }

  protected startNew(): void {
    this.openDialog(null);
  }

  protected startEdit(s: ServerSummary): void {
    this.openDialog(s);
  }

  protected label(c: ServerCategory): string {
    return CATEGORY_LABEL[c];
  }

  protected statusLabel(s: ServerSummary): string {
    return s.status === 'DISABLED' ? 'Desativado' : s.status === 'ONLINE' ? 'Online' : 'Offline';
  }

  /** Desativar tira o servidor dos leitores e encerra as conexões abertas, então pede confirmação; ativar não. */
  protected toggleActive(s: ServerSummary): void {
    const active = s.active === false;
    if (
      !active &&
      !this.confirm(
        `Desativar o servidor ${s.name}? Ele some para os usuários e as conexões abertas com ele são encerradas até que seja reativado.`,
      )
    )
      return;
    this.message.set(null);
    this.api.setServerActive(s.id, active).subscribe({
      next: () => this.load(),
      error: (err: unknown) => this.message.set(adminErrorMessage(err)),
    });
  }

  protected partialGroups(s: ServerSummary): ServerGroupRef[] {
    return (s.groups ?? []).filter((g) => g.partial);
  }

  /** O resultado aparece num aviso flutuante; falhas ficam até serem fechadas. */
  protected test(s: ServerSummary): void {
    this.snack.open(`${s.name}: testando conexão…`);
    this.api.testServer(s.id).subscribe({
      next: (r) =>
        r.ok
          ? this.notify(`${s.name}: OK: ${r.info?.serverInfo ?? 'agente respondeu'}`, true)
          : this.notify(`${s.name}: Falhou: ${r.error ?? 'erro'}`, false),
      error: () => this.notify(`${s.name}: Falhou: erro ao testar`, false),
    });
  }

  private notify(text: string, ok: boolean): void {
    this.snack.open(text, 'Fechar', ok ? { duration: 6000 } : {});
  }

  protected remove(s: ServerSummary): void {
    if (!this.confirm(`Excluir o servidor ${s.name}?`)) return;
    this.api.deleteServer(s.id).subscribe({
      next: () => this.load(),
      error: (err: unknown) => this.message.set(adminErrorMessage(err)),
    });
  }

  private openDialog(server: ServerSummary | null): void {
    this.message.set(null);
    this.dialog
      .open<ServerDialogComponent, ServerDialogData, boolean>(ServerDialogComponent, {
        data: { server, groups: this.allGroups() },
        width: '560px',
        maxWidth: '95vw',
      })
      .afterClosed()
      .subscribe((saved) => {
        if (saved) this.load();
      });
  }

  private load(): void {
    this.api.listServers().subscribe({
      next: (list) => this.servers.set(list),
      error: () => this.message.set('Não foi possível carregar os servidores.'),
    });
  }
}
