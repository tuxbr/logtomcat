import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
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
  ServerInput,
  ServerSummary,
  ServerType,
} from '../core/models';
import { adminErrorMessage } from './admin-errors';

@Component({
  selector: 'app-servers',
  imports: [
    MatTableModule,
    MatButtonModule,
    MatCardModule,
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

    @if (editing()) {
      <mat-card class="form">
        <mat-card-header>
          <mat-card-title>{{ editingId() === null ? 'Novo servidor' : 'Editar servidor' }}</mat-card-title>
        </mat-card-header>
        <mat-card-content>
          <mat-form-field appearance="outline" subscriptSizing="dynamic">
            <mat-label>Nome</mat-label>
            <input matInput [value]="name()" (input)="name.set(val($event))" />
          </mat-form-field>
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="url">
            <mat-label>URL do agente</mat-label>
            <input matInput placeholder="http://servidor:8080/logagent" [value]="baseUrl()" (input)="baseUrl.set(val($event))" />
          </mat-form-field>
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="small">
            <mat-label>Tipo</mat-label>
            <mat-select [value]="type()" (selectionChange)="setType($event.value)">
              <mat-option value="TOMCAT">Tomcat</mat-option>
              <mat-option value="DOCKER">Docker</mat-option>
            </mat-select>
          </mat-form-field>
          @if (type() === 'TOMCAT') {
            <mat-form-field appearance="outline" subscriptSizing="dynamic" class="small">
              <mat-label>Versão do Tomcat</mat-label>
              <input matInput [value]="tomcatVersion()" (input)="tomcatVersion.set(val($event))" />
            </mat-form-field>
          }
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="small">
            <mat-label>Categoria</mat-label>
            <mat-select [value]="category()" (selectionChange)="category.set($event.value)">
              <mat-option [value]="null">Sem categoria</mat-option>
              @for (c of categories; track c) {
                <mat-option [value]="c">{{ categoryLabel[c] }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="token">
            <mat-label>Token do agente</mat-label>
            <input matInput type="password" autocomplete="new-password" [value]="token()" (input)="token.set(val($event))" />
            @if (editingId() !== null) {
              <mat-hint>Deixe vazio para manter o token atual</mat-hint>
            }
          </mat-form-field>
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="wide">
            <mat-label>Grupos</mat-label>
            <mat-select multiple [value]="groupIds()" (selectionChange)="groupIds.set($event.value)">
              @for (g of allGroups(); track g.id) {
                <mat-option [value]="g.id">{{ g.name }}{{ g.active ? '' : ' (inativo)' }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
        </mat-card-content>
        <mat-card-actions>
          <button mat-flat-button type="button" (click)="save()" [disabled]="!canSave()">Salvar</button>
          <button mat-button type="button" (click)="cancel()">Cancelar</button>
          <button mat-button type="button" (click)="testForm()" [disabled]="!canTestForm()">Testar conexão</button>
          @if (formTestResult(); as r) {
            <span class="form-test" role="status">{{ r }}</span>
          }
        </mat-card-actions>
      </mat-card>
    }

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
    .form { margin-bottom: 16px; }
    mat-card-content { display: flex; flex-wrap: wrap; align-items: flex-start; gap: 16px 12px; padding-top: 12px; }
    mat-card-actions { padding: 16px; }
    .url { width: 360px; }
    .small { width: 190px; }
    .token { width: 320px; }
    .wide { width: 100%; }
    .filters { --ctl-h: 40px; display: flex; flex-wrap: wrap; align-items: center; gap: 12px; padding: 16px; border-bottom: 1px solid var(--lt-line); }
    .search { width: 320px; max-width: 100%; }
    .filter-select { width: 170px; }
    .empty-cell { padding: 20px 16px; color: var(--lt-ink-soft); }
    .muted { color: var(--lt-ink-soft); }
    .msg { background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); padding: 6px 10px; border-radius: 4px; }
    .dot { display: inline-block; width: 9px; height: 9px; border-radius: 50%; margin-right: 6px; background: #9e9e9e; }
    .dot.online { background: #2e7d32; }
    .parcial { font-size: 12px; color: var(--mat-sys-on-surface-variant); }
    .actions { white-space: nowrap; text-align: right; width: 56px; }
    .more svg { fill: currentColor; }
    .danger { color: var(--mat-sys-error); }
    .form-test { margin-left: 8px; }
    tr.inativo td:not(.actions) { color: var(--mat-sys-on-surface-variant); }
  `,
})
export class ServersComponent {
  private readonly api = inject(ApiService);
  private readonly confirm = inject(CONFIRM);

  private readonly snack = inject(MatSnackBar);

  protected readonly columns = ['status', 'name', 'category', 'baseUrl', 'type', 'tomcatVersion', 'groups', 'actions'];
  protected readonly servers = signal<ServerSummary[]>([]);
  protected readonly query = signal('');
  protected readonly statusFilter = signal<ServerSummary['status'] | null>(null);
  protected readonly typeFilter = signal<ServerType | null>(null);
  protected readonly hasFilters = computed(
    () => this.query().trim() !== '' || this.statusFilter() !== null || this.typeFilter() !== null,
  );
  protected readonly filteredServers = computed(() => {
    const q = this.query().trim().toLocaleLowerCase('pt-BR');
    const status = this.statusFilter();
    const type = this.typeFilter();
    return this.servers().filter((s) => {
      if (status !== null && s.status !== status) return false;
      if (type !== null && s.type !== type) return false;
      if (!q) return true;
      return s.name.toLocaleLowerCase('pt-BR').includes(q) || s.baseUrl.toLocaleLowerCase('pt-BR').includes(q);
    });
  });
  protected readonly message = signal<string | null>(null);

  protected readonly editing = signal(false);
  /** null = novo servidor. */
  protected readonly editingId = signal<number | null>(null);
  protected readonly name = signal('');
  protected readonly baseUrl = signal('');
  protected readonly type = signal<ServerType>('TOMCAT');
  protected readonly tomcatVersion = signal('');
  protected readonly category = signal<ServerCategory | null>(null);
  protected readonly categories = CATEGORIES;
  protected readonly categoryLabel = CATEGORY_LABEL;
  protected readonly token = signal('');
  protected readonly groupIds = signal<number[]>([]);
  protected readonly allGroups = signal<AccessGroup[]>([]);
  protected readonly saving = signal(false);

  protected readonly canSave = computed(
    () =>
      !this.saving() &&
      this.name().trim() !== '' &&
      this.baseUrl().trim() !== '' &&
      (this.editingId() !== null || this.token().trim() !== ''),
  );

  protected readonly formTestResult = signal<string | null>(null);
  protected readonly formTesting = signal(false);
  /** Ao editar, token vazio usa o token guardado. */
  protected readonly canTestForm = computed(
    () =>
      !this.formTesting() &&
      this.baseUrl().trim() !== '' &&
      (this.editingId() !== null || this.token().trim() !== ''),
  );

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
  }

  protected startNew(): void {
    this.fill(null, '', '', 'TOMCAT', '');
  }

  protected startEdit(s: ServerSummary): void {
    this.fill(s.id, s.name, s.baseUrl, s.type, s.tomcatVersion ?? '');
    this.category.set(s.category ?? null);
    this.groupIds.set((s.groups ?? []).map((g) => g.id));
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

  protected setType(t: ServerType): void {
    this.type.set(t);
    if (t === 'DOCKER') this.tomcatVersion.set('');
  }

  protected cancel(): void {
    this.editing.set(false);
    this.message.set(null);
  }

  protected save(): void {
    if (!this.canSave()) return;
    const body: ServerInput = {
      name: this.name().trim(),
      baseUrl: this.baseUrl().trim(),
      type: this.type(),
      tomcatVersion: this.type() === 'DOCKER' ? '' : this.tomcatVersion().trim(),
      token: this.token().trim(),
      category: this.category(),
      groupIds: this.groupIds(),
    };
    const id = this.editingId();
    const call = id === null ? this.api.createServer(body) : this.api.updateServer(id, body);
    this.saving.set(true);
    this.message.set(null);
    call.subscribe({
      next: () => {
        this.saving.set(false);
        this.editing.set(false);
        this.token.set('');
        this.load();
      },
      error: (err: unknown) => {
        this.saving.set(false);
        this.message.set(adminErrorMessage(err));
      },
    });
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

  protected testForm(): void {
    if (!this.canTestForm()) return;
    this.formTesting.set(true);
    this.formTestResult.set('Testando…');
    this.api
      .testServerDraft({ id: this.editingId(), baseUrl: this.baseUrl().trim(), token: this.token().trim() })
      .subscribe({
        next: (r) => {
          this.formTesting.set(false);
          this.formTestResult.set(r.ok ? `OK: ${r.info?.serverInfo ?? 'agente respondeu'}` : `Falhou: ${r.error ?? 'erro'}`);
        },
        error: (err: unknown) => {
          this.formTesting.set(false);
          this.formTestResult.set(`Falhou: ${adminErrorMessage(err)}`);
        },
      });
  }

  protected remove(s: ServerSummary): void {
    if (!this.confirm(`Excluir o servidor ${s.name}?`)) return;
    this.api.deleteServer(s.id).subscribe({
      next: () => this.load(),
      error: (err: unknown) => this.message.set(adminErrorMessage(err)),
    });
  }

  private fill(id: number | null, name: string, baseUrl: string, type: ServerType, version: string): void {
    this.editingId.set(id);
    this.name.set(name);
    this.baseUrl.set(baseUrl);
    this.type.set(type);
    this.tomcatVersion.set(version);
    this.token.set('');
    this.category.set(null);
    this.groupIds.set([]);
    this.message.set(null);
    this.formTestResult.set(null);
    this.editing.set(true);
  }

  private load(): void {
    this.api.listServers().subscribe({
      next: (list) => this.servers.set(list),
      error: () => this.message.set('Não foi possível carregar os servidores.'),
    });
  }
}
