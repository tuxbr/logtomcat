import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatMenuModule } from '@angular/material/menu';
import { MatSelectModule } from '@angular/material/select';
import { MatTableModule } from '@angular/material/table';
import { ApiService } from '../core/api.service';
import { AuthService } from '../core/auth.service';
import { CONFIRM } from '../core/dialogs';
import { AppUserRow, Profile } from '../core/models';
import { adminErrorMessage } from './admin-errors';
import { CreateUserDialogComponent, CreateUserDialogData } from './create-user-dialog.component';
import { ResetPasswordDialogComponent, ResetPasswordResult } from './reset-password-dialog.component';

type StatusFilter = 'ALL' | 'ACTIVE' | 'INACTIVE';

function normalize(text: string): string {
  return text
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLocaleLowerCase('pt-BR');
}

@Component({
  selector: 'app-users',
  imports: [MatTableModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule, MatMenuModule],
  host: { class: 'page' },
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="page-head">
      <div>
        <h1 class="page-title">Usuários</h1>
        <p class="page-lede">O acesso aos servidores vem dos grupos, diretamente ou pelos perfis.</p>
      </div>
      <button mat-flat-button type="button" (click)="openCreate()">Novo usuário</button>
    </header>

    @if (message(); as m) {
      <p class="msg" [class.ok]="m.ok" role="status">{{ m.text }}</p>
    }

    <div class="surface">
    <section class="filters lt-compact" aria-label="Filtros">
      <mat-form-field appearance="outline" subscriptSizing="dynamic" class="search">
        <mat-label>Login ou nome</mat-label>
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

    <table mat-table [dataSource]="filteredUsers()">
      <ng-container matColumnDef="fullName">
        <th mat-header-cell *matHeaderCellDef>Nome</th>
        <td mat-cell *matCellDef="let u">
          <input class="row-name" maxlength="150" [attr.aria-label]="'Nome de ' + u.username" [value]="u.fullName"
                 (change)="rename(u, $event)" (keydown.enter)="$any($event.target).blur()" />
        </td>
      </ng-container>
      <ng-container matColumnDef="username">
        <th mat-header-cell *matHeaderCellDef>Login</th>
        <td mat-cell *matCellDef="let u">
          {{ u.username }}@if (u.username === me()) { (você) }
          @if (u.initialAdmin) { <span class="tag">Inicial</span> }
          @if (u.mustChangePassword) { <span class="tag">Troca pendente</span> }
        </td>
      </ng-container>
      <ng-container matColumnDef="profiles">
        <th mat-header-cell *matHeaderCellDef>Perfis</th>
        <td mat-cell *matCellDef="let u">
          <mat-select multiple class="row-select" aria-label="Perfis" placeholder="Sem perfis" [value]="rowValue(u)"
                      (selectionChange)="rowSelect(u, $event.value)" (openedChange)="rowClosed(u, $event)">
            <mat-select-trigger>{{ rowNames(u) }}</mat-select-trigger>
            @for (p of profiles(); track p.id) {
              @if (p.active || has(u, p)) {
                <mat-option [value]="p.id" [disabled]="systemLocked(u, p)">{{ p.name }}{{ p.active ? '' : ' (inativo)' }}</mat-option>
              }
            }
          </mat-select>
        </td>
      </ng-container>
      <ng-container matColumnDef="active">
        <th mat-header-cell *matHeaderCellDef>Situação</th>
        <td mat-cell *matCellDef="let u">{{ u.active ? 'Ativo' : 'Inativo' }}</td>
      </ng-container>
      <ng-container matColumnDef="actions">
        <th mat-header-cell *matHeaderCellDef></th>
        <td mat-cell *matCellDef="let u" class="actions">
          <button
            mat-icon-button
            type="button"
            class="more"
            [matMenuTriggerFor]="actionsMenu"
            [matMenuTriggerData]="{ u: u }"
            [attr.aria-label]="'Ações do usuário ' + u.username"
          >
            <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><circle cx="12" cy="5" r="2" /><circle cx="12" cy="12" r="2" /><circle cx="12" cy="19" r="2" /></svg>
          </button>
        </td>
      </ng-container>
      <tr mat-header-row *matHeaderRowDef="columns"></tr>
      <tr mat-row *matRowDef="let row; columns: columns"></tr>
    </table>
    @if (hasFilter() && filteredUsers().length === 0) {
      <p class="empty" role="status">Nenhum usuário encontrado.</p>
    }
    </div>

    <mat-menu #actionsMenu="matMenu" xPosition="before">
      <ng-template matMenuContent let-u="u">
        <button mat-menu-item type="button" (click)="resetPassword(u)">Redefinir senha</button>
        <button mat-menu-item type="button" [disabled]="u.initialAdmin && u.active" (click)="toggleActive(u)">{{ u.active ? 'Desativar' : 'Ativar' }}</button>
        <button mat-menu-item type="button" class="danger" [disabled]="u.initialAdmin || u.username === me()" (click)="remove(u)">Excluir</button>
      </ng-template>
    </mat-menu>
  `,
  styles: `
    .filters { --ctl-h: 40px; display: flex; flex-wrap: wrap; align-items: center; gap: 12px; padding: 16px; border-bottom: 1px solid var(--lt-line); }
    .search { flex: 1 1 240px; max-width: 340px; }
    .status { width: 160px; }
    .empty { margin: 0; padding: 20px 16px; color: var(--lt-ink-soft); text-align: center; }
    .msg { padding: 6px 10px; border-radius: 4px; background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); }
    .msg.ok { background: var(--mat-sys-secondary-container); color: var(--mat-sys-on-secondary-container); }
    .row-name { width: 100%; max-width: 260px; box-sizing: border-box; font: inherit; color: inherit; background: transparent;
      border: 1px solid transparent; border-radius: 6px; padding: 4px 8px; margin-left: -8px; }
    .row-name:hover { border-color: var(--lt-line); }
    .row-name:focus { border-color: var(--lt-signal); background: var(--lt-field); outline: none; }
    .row-select { max-width: 220px; }
    .actions { white-space: nowrap; text-align: right; width: 56px; }
    .danger { color: var(--mat-sys-error); }
    .more svg { fill: currentColor; }
    .tag { margin-left: 6px; padding: 1px 6px; border-radius: 8px; font-size: 12px; background: var(--mat-sys-secondary-container); color: var(--mat-sys-on-secondary-container); }
  `,
})
export class UsersComponent {
  private readonly api = inject(ApiService);
  private readonly dialog = inject(MatDialog);
  private readonly auth = inject(AuthService);
  private readonly confirm = inject(CONFIRM);
  protected readonly me = computed(() => this.auth.user()?.username ?? null);

  protected readonly columns = ['username', 'fullName', 'profiles', 'active', 'actions'];
  protected readonly users = signal<AppUserRow[]>([]);
  protected readonly search = signal('');
  protected readonly statusFilter = signal<StatusFilter>('ALL');
  protected readonly hasFilter = computed(() => this.search().trim() !== '' || this.statusFilter() !== 'ALL');
  protected readonly filteredUsers = computed(() => {
    const term = normalize(this.search().trim());
    const status = this.statusFilter();
    return this.users().filter((u) => {
      if (status === 'ACTIVE' && !u.active) return false;
      if (status === 'INACTIVE' && u.active) return false;
      if (!term) return true;
      return normalize(u.username).includes(term) || normalize(u.fullName).includes(term);
    });
  });
  protected readonly message = signal<{ text: string; ok: boolean } | null>(null);
  protected readonly profiles = signal<Profile[]>([]);
  /** Perfil desativado não recebe novos usuários. */
  protected readonly activeProfiles = computed(() => this.profiles().filter((p) => p.active));

  /** Quem já tem um perfil desativado continua vendo-o na linha, para poder retirá-lo. */
  protected has(u: AppUserRow, p: Profile): boolean {
    return u.profiles.some((r) => r.id === p.id);
  }

  /** O usuário inicial não pode perder o Administrador: a opção fica travada na linha dele. */
  protected systemLocked(u: AppUserRow, p: Profile): boolean {
    return u.initialAdmin && p.system;
  }
  /** Seleção pendente por usuário, enviada quando o painel fecha. */
  private readonly pending = signal<Record<number, number[]>>({});

  constructor() {
    this.load();
    this.api.listProfiles().subscribe({
      next: (l) => this.profiles.set(l),
      error: () => this.message.set({ text: 'Não foi possível carregar os perfis.', ok: false }),
    });
  }

  protected rowNames(u: AppUserRow): string {
    const pend = this.pending()[u.id];
    if (!pend) return u.profiles.map((p) => p.name).join(' · ');
    return this.profiles()
      .filter((p) => pend.includes(p.id))
      .map((p) => p.name)
      .join(' · ');
  }

  protected rowValue(u: AppUserRow): number[] {
    return this.pending()[u.id] ?? u.profiles.map((p) => p.id);
  }

  protected rowSelect(u: AppUserRow, ids: number[]): void {
    this.pending.update((m) => ({ ...m, [u.id]: ids }));
  }

  /** Envia uma única vez ao fechar o painel, e só se a seleção mudou. */
  protected rowClosed(u: AppUserRow, opened: boolean): void {
    if (opened) return;
    const ids = this.pending()[u.id];
    if (!ids) return;
    const current = u.profiles.map((p) => p.id);
    const same = ids.length === current.length && ids.every((id) => current.includes(id));
    if (same) {
      this.dropPending(u.id);
      return;
    }
    this.update(u, { profileIds: ids });
  }

  private dropPending(id: number): void {
    this.pending.update(({ [id]: _, ...rest }) => rest);
  }

  protected val(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected clearFilters(): void {
    this.search.set('');
    this.statusFilter.set('ALL');
  }

  protected openCreate(): void {
    this.dialog
      .open<CreateUserDialogComponent, CreateUserDialogData, AppUserRow>(CreateUserDialogComponent, {
        data: { profiles: this.activeProfiles() },
      })
      .afterClosed()
      .subscribe((u) => {
        if (!u) return;
        this.message.set({ text: `Usuário ${u.username} criado.`, ok: true });
        this.load();
      });
  }

  /** Salva o nome editado na linha; em branco não vale e volta ao nome atual. */
  protected rename(u: AppUserRow, e: Event): void {
    const input = e.target as HTMLInputElement;
    const name = input.value.trim();
    if (name === '') {
      input.value = u.fullName;
      this.message.set({ text: 'O nome é obrigatório.', ok: false });
      return;
    }
    if (name === u.fullName) {
      input.value = name;
      return;
    }
    this.update(u, { fullName: name });
  }

  protected toggleActive(u: AppUserRow): void {
    this.update(u, { active: !u.active });
  }

  /** Exclusão é definitiva (grupos e permissões do usuário saem junto), então pede confirmação. */
  protected remove(u: AppUserRow): void {
    if (!this.confirm(`Excluir o usuário ${u.username}? Isso não pode ser desfeito; para só bloquear o acesso, use Desativar.`)) return;
    this.message.set(null);
    this.api.deleteUser(u.id).subscribe({
      next: () => {
        this.message.set({ text: `Usuário ${u.username} excluído.`, ok: true });
        this.load();
      },
      error: (err: unknown) => {
        this.fail(err);
        this.load();
      },
    });
  }

  protected resetPassword(u: AppUserRow): void {
    this.dialog
      .open<ResetPasswordDialogComponent, { username: string }, ResetPasswordResult>(ResetPasswordDialogComponent, {
        data: { username: u.username },
      })
      .afterClosed()
      .subscribe((r) => {
        if (!r) return;
        this.message.set(null);
        this.api.resetPassword(u.id, r.password, r.mustChangePassword).subscribe({
          next: () => {
            this.message.set({ text: `Senha de ${u.username} redefinida.`, ok: true });
            this.load();
          },
          error: (err: unknown) => this.fail(err),
        });
      });
  }

  private update(u: AppUserRow, body: { active?: boolean; profileIds?: number[]; fullName?: string }): void {
    this.message.set(null);
    this.api.updateUser(u.id, body).subscribe({
      next: () => {
        this.dropPending(u.id);
        this.load();
      },
      error: (err: unknown) => {
        this.fail(err);
        this.dropPending(u.id);
        this.load(); // desfaz a mudança visual do select
      },
    });
  }

  private fail(err: unknown): void {
    this.message.set({ text: adminErrorMessage(err), ok: false });
  }

  private load(): void {
    this.api.listUsers().subscribe({
      next: (list) => this.users.set(list),
      error: () => this.message.set({ text: 'Não foi possível carregar os usuários.', ok: false }),
    });
  }
}
