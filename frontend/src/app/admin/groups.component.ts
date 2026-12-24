import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatMenuModule } from '@angular/material/menu';
import { MatSelectModule } from '@angular/material/select';
import { MatTableModule } from '@angular/material/table';
import { ApiService } from '../core/api.service';
import { CONFIRM } from '../core/dialogs';
import {
  ACTION_LABEL,
  AccessGroup,
  AppUserRow,
  GRANTABLE_ACTIONS,
  Profile,
  ServerAction,
  ServerSummary,
} from '../core/models';
import { adminErrorMessage } from './admin-errors';
import { GroupDialogComponent, GroupDialogData } from './group-dialog.component';

type StatusFilter = 'ALL' | 'ACTIVE' | 'INACTIVE';

function normalize(text: string): string {
  return text
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLocaleLowerCase('pt-BR');
}

@Component({
  selector: 'app-groups',
  imports: [MatTableModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule, MatMenuModule],
  host: { class: 'page' },
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="page-head">
      <div>
        <h1 class="page-title">Grupos</h1>
        <p class="page-lede">Um grupo dá a seus usuários acesso a servidores, com as ações escolhidas.</p>
      </div>
      <button mat-flat-button type="button" (click)="startNew()">Novo grupo</button>
    </header>

    @if (message(); as msg) {
      <p class="msg" role="alert">{{ msg }}</p>
    }

    <div class="surface">
      <section class="filters lt-compact" aria-label="Filtros">
        <mat-form-field appearance="outline" subscriptSizing="dynamic" class="search">
          <mat-label>Nome</mat-label>
          <input matInput type="search" [value]="search()" (input)="search.set(val($event))" />
        </mat-form-field>
        <mat-form-field appearance="outline" subscriptSizing="dynamic" class="status">
          <mat-label>Situação</mat-label>
          <mat-select [value]="statusFilter()" (selectionChange)="statusFilter.set($event.value)">
            <mat-option value="ALL">Todas</mat-option>
            <mat-option value="ACTIVE">Ativo</mat-option>
            <mat-option value="INACTIVE">Inativo</mat-option>
          </mat-select>
        </mat-form-field>
        @if (hasFilter()) {
          <button mat-button type="button" (click)="clearFilters()">Limpar</button>
        }
      </section>

      <table mat-table [dataSource]="filteredGroups()">
        <ng-container matColumnDef="name">
          <th mat-header-cell *matHeaderCellDef>Nome</th>
          <td mat-cell *matCellDef="let g">{{ g.name }}</td>
        </ng-container>
        <ng-container matColumnDef="actions">
          <th mat-header-cell *matHeaderCellDef>Ações</th>
          <td mat-cell *matCellDef="let g">{{ actionsText(g) }}</td>
        </ng-container>
        <ng-container matColumnDef="servers">
          <th mat-header-cell *matHeaderCellDef>Servidores</th>
          <td mat-cell *matCellDef="let g">{{ g.servers.length }}</td>
        </ng-container>
        <ng-container matColumnDef="users">
          <th mat-header-cell *matHeaderCellDef>Usuários</th>
          <td mat-cell *matCellDef="let g">{{ g.users.length }}</td>
        </ng-container>
        <ng-container matColumnDef="profiles">
          <th mat-header-cell *matHeaderCellDef>Perfis</th>
          <td mat-cell *matCellDef="let g">{{ g.profiles.length }}</td>
        </ng-container>
        <ng-container matColumnDef="active">
          <th mat-header-cell *matHeaderCellDef>Situação</th>
          <td mat-cell *matCellDef="let g">{{ g.active ? 'Ativo' : 'Inativo' }}</td>
        </ng-container>
        <ng-container matColumnDef="buttons">
          <th mat-header-cell *matHeaderCellDef></th>
          <td mat-cell *matCellDef="let g" class="buttons">
            <button
              mat-icon-button
              type="button"
              class="more"
              [matMenuTriggerFor]="actionsMenu"
              [matMenuTriggerData]="{ g: g }"
              [attr.aria-label]="'Ações do grupo ' + g.name"
            >
              <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><circle cx="12" cy="5" r="2" /><circle cx="12" cy="12" r="2" /><circle cx="12" cy="19" r="2" /></svg>
            </button>
          </td>
        </ng-container>
        <tr mat-header-row *matHeaderRowDef="columns"></tr>
        <tr mat-row *matRowDef="let row; columns: columns" [class.inativo]="!row.active"></tr>
      </table>
      @if (hasFilter() && filteredGroups().length === 0) {
        <p class="empty" role="status">Nenhum grupo encontrado.</p>
      }
    </div>

    <mat-menu #actionsMenu="matMenu" xPosition="before">
      <ng-template matMenuContent let-g="g">
        <button mat-menu-item type="button" (click)="startEdit(g)">Editar</button>
        <button mat-menu-item type="button" (click)="toggleActive(g)">{{ g.active ? 'Desativar' : 'Ativar' }}</button>
        <button mat-menu-item type="button" class="danger" (click)="remove(g)">Excluir</button>
      </ng-template>
    </mat-menu>
  `,
  styles: `
    .filters { --ctl-h: 40px; display: flex; flex-wrap: wrap; align-items: center; gap: 12px; padding: 16px; border-bottom: 1px solid var(--lt-line); }
    .search { flex: 1 1 240px; max-width: 340px; }
    .status { width: 160px; }
    .empty { margin: 0; padding: 20px 16px; color: var(--lt-ink-soft); text-align: center; }
    .msg { background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); padding: 8px 12px; border-radius: 6px; }
    .buttons { white-space: nowrap; text-align: right; width: 56px; }
    .more svg { fill: currentColor; }
    .danger { color: var(--mat-sys-error); }
    tr.inativo td:not(.buttons) { color: var(--mat-sys-on-surface-variant); }
  `,
})
export class GroupsComponent {
  private readonly api = inject(ApiService);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(CONFIRM);

  protected readonly columns = ['name', 'actions', 'servers', 'users', 'profiles', 'active', 'buttons'];
  protected readonly groups = signal<AccessGroup[]>([]);
  protected readonly search = signal('');
  protected readonly statusFilter = signal<StatusFilter>('ALL');
  protected readonly hasFilter = computed(() => this.search().trim() !== '' || this.statusFilter() !== 'ALL');
  protected readonly filteredGroups = computed(() => {
    const term = normalize(this.search().trim());
    const status = this.statusFilter();
    return this.groups().filter((g) => {
      if (status === 'ACTIVE' && !g.active) return false;
      if (status === 'INACTIVE' && g.active) return false;
      if (!term) return true;
      return normalize(g.name).includes(term);
    });
  });
  protected readonly allServers = signal<ServerSummary[]>([]);
  protected readonly allUsers = signal<AppUserRow[]>([]);
  protected readonly allProfiles = signal<Profile[]>([]);
  protected readonly message = signal<string | null>(null);

  constructor() {
    this.load();
    this.api.listServers().subscribe({
      next: (l) => this.allServers.set(l),
      error: () => this.message.set('Não foi possível carregar os servidores.'),
    });
    this.api.listUsers().subscribe({
      next: (l) => this.allUsers.set(l),
      error: () => this.message.set('Não foi possível carregar os usuários.'),
    });
    this.api.listProfiles().subscribe({
      next: (l) => this.allProfiles.set(l),
      error: () => this.message.set('Não foi possível carregar os perfis.'),
    });
  }

  protected val(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected clearFilters(): void {
    this.search.set('');
    this.statusFilter.set('ALL');
  }

  /** VIEW é implícita, então a coluna sempre começa com "Ver". */
  protected actionsText(g: AccessGroup): string {
    const granted = GRANTABLE_ACTIONS.filter((a) => g.actions.includes(a));
    return ['VIEW' as ServerAction, ...granted].map((a) => ACTION_LABEL[a]).join(' · ');
  }

  protected startNew(): void {
    this.openDialog(null);
  }

  protected startEdit(g: AccessGroup): void {
    this.openDialog(g);
  }

  private openDialog(group: AccessGroup | null): void {
    this.dialog
      .open<GroupDialogComponent, GroupDialogData, AccessGroup>(GroupDialogComponent, {
        data: {
          group,
          servers: this.allServers(),
          users: this.allUsers(),
          profiles: this.allProfiles(),
        },
        width: '860px',
        maxWidth: '95vw',
      })
      .afterClosed()
      .subscribe((saved) => {
        if (!saved) return;
        this.message.set(null);
        this.load();
      });
  }

  /** Desativar corta o acesso dos membros na hora, então pede confirmação; reativar não. */
  protected toggleActive(g: AccessGroup): void {
    if (g.active && !this.confirm(`Desativar o grupo ${g.name}? ${g.users.length} usuário(s) perderão o acesso dado por ele até que seja reativado.`)) return;
    this.message.set(null);
    this.api.setGroupActive(g.id, !g.active).subscribe({
      next: () => this.load(),
      error: (err: unknown) => this.message.set(adminErrorMessage(err)),
    });
  }

  protected remove(g: AccessGroup): void {
    if (!this.confirm(`Excluir o grupo ${g.name}? ${g.users.length} usuário(s) perderão o acesso dado por ele.`)) return;
    this.api.deleteGroup(g.id).subscribe({
      next: () => this.load(),
      error: (err: unknown) => this.message.set(adminErrorMessage(err)),
    });
  }

  private load(): void {
    this.api.listGroups().subscribe({
      next: (list) => this.groups.set(list),
      error: () => this.message.set('Não foi possível carregar os grupos.'),
    });
  }
}
