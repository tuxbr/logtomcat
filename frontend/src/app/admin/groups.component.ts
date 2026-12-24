import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatMenuModule } from '@angular/material/menu';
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

@Component({
  selector: 'app-groups',
  imports: [MatTableModule, MatButtonModule, MatMenuModule],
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
      <table mat-table [dataSource]="groups()">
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
