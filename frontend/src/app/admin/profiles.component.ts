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
import { Profile } from '../core/models';
import { adminErrorMessage } from './admin-errors';
import { ProfileDialogComponent, ProfileDialogData } from './profile-dialog.component';

type StatusFilter = 'ALL' | 'ACTIVE' | 'INACTIVE';

function normalize(text: string): string {
  return text
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLocaleLowerCase('pt-BR');
}

@Component({
  selector: 'app-profiles',
  imports: [MatTableModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule, MatMenuModule],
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

      <table mat-table [dataSource]="filteredProfiles()">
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
          <td mat-cell *matCellDef="let p">
            @if (p.description?.trim()) {
              {{ p.description }}
            } @else {
              <span class="muted">—</span>
            }
          </td>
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
      @if (hasFilter() && filteredProfiles().length === 0) {
        <p class="empty" role="status">Nenhum perfil encontrado.</p>
      }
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
    .filters { --ctl-h: 40px; display: flex; flex-wrap: wrap; align-items: center; gap: 12px; padding: 16px; border-bottom: 1px solid var(--lt-line); }
    .search { flex: 1 1 240px; max-width: 340px; }
    .status { width: 160px; }
    .empty { margin: 0; padding: 20px 16px; color: var(--lt-ink-soft); text-align: center; }
    .muted { color: var(--lt-ink-soft); }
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
  protected readonly search = signal('');
  protected readonly statusFilter = signal<StatusFilter>('ALL');
  protected readonly hasFilter = computed(() => this.search().trim() !== '' || this.statusFilter() !== 'ALL');
  protected readonly filteredProfiles = computed(() => {
    const term = normalize(this.search().trim());
    const status = this.statusFilter();
    return this.profiles().filter((p) => {
      if (status === 'ACTIVE' && !p.active) return false;
      if (status === 'INACTIVE' && p.active) return false;
      if (!term) return true;
      return normalize(p.name).includes(term);
    });
  });
  protected readonly message = signal<string | null>(null);

  constructor() {
    this.load();
  }

  protected val(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected clearFilters(): void {
    this.search.set('');
    this.statusFilter.set('ALL');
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
