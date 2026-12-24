import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatMenuModule } from '@angular/material/menu';
import { MatTableModule } from '@angular/material/table';
import { ApiService } from '../core/api.service';
import { CONFIRM } from '../core/dialogs';
import { Profile } from '../core/models';
import { adminErrorMessage } from './admin-errors';
import { ProfileDialogComponent, ProfileDialogData } from './profile-dialog.component';

@Component({
  selector: 'app-profiles',
  imports: [MatTableModule, MatButtonModule, MatMenuModule],
  host: { class: 'page' },
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="page-head">
      <div>
        <h1 class="page-title">Perfis</h1>
        <p class="page-lede">Um perfil agrupa usuários. Grupos e servidores podem dar acesso a um perfil inteiro. Perfil desativado não recebe novos usuários.</p>
      </div>
      <button mat-flat-button type="button" (click)="startNew()">Novo perfil</button>
    </header>

    @if (message(); as msg) {
      <p class="msg" role="alert">{{ msg }}</p>
    }

    <div class="surface">
      <table mat-table [dataSource]="profiles()">
        <ng-container matColumnDef="name">
          <th mat-header-cell *matHeaderCellDef>Nome</th>
          <td mat-cell *matCellDef="let p">
            {{ p.name }}
            @if (p.system) {
              <span class="tag">Sistema</span>
            }
          </td>
        </ng-container>
        <ng-container matColumnDef="description">
          <th mat-header-cell *matHeaderCellDef>Descrição</th>
          <td mat-cell *matCellDef="let p">{{ p.description }}</td>
        </ng-container>
        <ng-container matColumnDef="users">
          <th mat-header-cell *matHeaderCellDef>Usuários</th>
          <td mat-cell *matCellDef="let p">{{ p.userCount }}</td>
        </ng-container>
        <ng-container matColumnDef="active">
          <th mat-header-cell *matHeaderCellDef>Situação</th>
          <td mat-cell *matCellDef="let p">{{ p.active ? 'Ativo' : 'Inativo' }}</td>
        </ng-container>
        <ng-container matColumnDef="buttons">
          <th mat-header-cell *matHeaderCellDef></th>
          <td mat-cell *matCellDef="let p" class="buttons">
            <button
              mat-icon-button
              type="button"
              class="more"
              [matMenuTriggerFor]="actionsMenu"
              [matMenuTriggerData]="{ p: p }"
              [attr.aria-label]="'Ações do perfil ' + p.name"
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
      <ng-template matMenuContent let-p="p">
        <button mat-menu-item type="button" (click)="startEdit(p)">Editar</button>
        @if (!p.system) {
          <button mat-menu-item type="button" (click)="toggleActive(p)">{{ p.active ? 'Desativar' : 'Ativar' }}</button>
          <button mat-menu-item type="button" class="danger" (click)="remove(p)">Excluir</button>
        }
      </ng-template>
    </mat-menu>
  `,
  styles: `
    .tag { margin-left: 6px; padding: 1px 8px; border-radius: 10px; font-size: 0.75rem; background: var(--mat-sys-secondary-container); color: var(--mat-sys-on-secondary-container); }
    .msg { background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); padding: 6px 10px; border-radius: 4px; }
    .buttons { white-space: nowrap; text-align: right; width: 56px; }
    .more svg { fill: currentColor; }
    .danger { color: var(--mat-sys-error); }
    tr.inativo td:not(.buttons) { color: var(--mat-sys-on-surface-variant); }
  `,
})
export class ProfilesComponent {
  private readonly api = inject(ApiService);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(CONFIRM);

  protected readonly columns = ['name', 'description', 'users', 'active', 'buttons'];
  protected readonly profiles = signal<Profile[]>([]);
  protected readonly message = signal<string | null>(null);

  constructor() {
    this.load();
  }

  protected startNew(): void {
    this.openDialog(null);
  }

  protected startEdit(p: Profile): void {
    this.openDialog(p);
  }

  private openDialog(profile: Profile | null): void {
    this.dialog
      .open<ProfileDialogComponent, ProfileDialogData, Profile>(ProfileDialogComponent, {
        data: { profile },
      })
      .afterClosed()
      .subscribe((saved) => {
        if (!saved) return;
        this.message.set(null);
        this.load();
      });
  }

  /** Desativar só impede novos usuários; quem já tem o perfil continua com ele, então não pede confirmação. */
  protected toggleActive(p: Profile): void {
    this.message.set(null);
    this.api.setProfileActive(p.id, !p.active).subscribe({
      next: () => this.load(),
      error: (err: unknown) => this.message.set(adminErrorMessage(err)),
    });
  }

  protected remove(p: Profile): void {
    if (!this.confirm(`Excluir o perfil ${p.name}? ${p.userCount} usuário(s) perderão os acessos dados por ele.`)) return;
    this.api.deleteProfile(p.id).subscribe({
      next: () => this.load(),
      error: (err: unknown) => this.message.set(adminErrorMessage(err)),
    });
  }

  private load(): void {
    this.api.listProfiles().subscribe({
      next: (list) => this.profiles.set(list),
      error: () => this.message.set('Não foi possível carregar os perfis.'),
    });
  }
}
