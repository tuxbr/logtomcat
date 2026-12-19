import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatTableModule } from '@angular/material/table';
import { ApiService } from '../core/api.service';
import { AuthService } from '../core/auth.service';
import { PROMPT } from '../core/dialogs';
import { AppUserRow, Role } from '../core/models';
import { adminErrorMessage } from './admin-errors';

const MIN_PASSWORD = 8;

@Component({
  selector: 'app-users',
  imports: [MatTableModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule],
  host: { class: 'page' },
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="page-head">
      <div>
        <h1 class="page-title">Usuários</h1>
        <p class="page-lede">Leitores veem os logs de todos os servidores. Admins também cadastram servidores e usuários.</p>
      </div>
    </header>

    <section class="new">
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Usuário</mat-label>
        <input matInput autocomplete="off" [value]="newUsername()" (input)="newUsername.set(val($event))" />
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Senha (mín. 8)</mat-label>
        <input matInput type="password" autocomplete="new-password" [value]="newPassword()" (input)="newPassword.set(val($event))" />
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic" class="role">
        <mat-label>Papel</mat-label>
        <mat-select [value]="newRole()" (selectionChange)="newRole.set($event.value)">
          <mat-option value="LEITOR">Leitor</mat-option>
          <mat-option value="ADMIN">Admin</mat-option>
        </mat-select>
      </mat-form-field>
      <button mat-flat-button type="button" (click)="create()" [disabled]="!canCreate()">Criar usuário</button>
    </section>

    @if (message(); as m) {
      <p class="msg" [class.ok]="m.ok" role="status">{{ m.text }}</p>
    }

    <div class="surface">
    <table mat-table [dataSource]="users()">
      <ng-container matColumnDef="username">
        <th mat-header-cell *matHeaderCellDef>Usuário</th>
        <td mat-cell *matCellDef="let u">
          {{ u.username }}@if (u.username === me()) { (você) }
        </td>
      </ng-container>
      <ng-container matColumnDef="role">
        <th mat-header-cell *matHeaderCellDef>Papel</th>
        <td mat-cell *matCellDef="let u">
          <mat-select class="inline-select" [value]="u.role" (selectionChange)="changeRole(u, $event.value)" aria-label="Papel">
            <mat-option value="LEITOR">Leitor</mat-option>
            <mat-option value="ADMIN">Admin</mat-option>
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
          <button mat-button type="button" (click)="toggleActive(u)">{{ u.active ? 'Desativar' : 'Ativar' }}</button>
          <button mat-button type="button" (click)="resetPassword(u)">Redefinir senha</button>
        </td>
      </ng-container>
      <tr mat-header-row *matHeaderRowDef="columns"></tr>
      <tr mat-row *matRowDef="let row; columns: columns"></tr>
    </table>
    </div>
  `,
  styles: `
    .new { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 12px; }
    .role { width: 140px; }
    .inline-select { width: 110px; }
    .msg { padding: 6px 10px; border-radius: 4px; background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); }
    .msg.ok { background: var(--mat-sys-secondary-container); color: var(--mat-sys-on-secondary-container); }
    .actions { white-space: nowrap; text-align: right; }
  `,
})
export class UsersComponent {
  private readonly api = inject(ApiService);
  private readonly prompt = inject(PROMPT);
  private readonly auth = inject(AuthService);
  protected readonly me = computed(() => this.auth.user()?.username ?? null);

  protected readonly columns = ['username', 'role', 'active', 'actions'];
  protected readonly users = signal<AppUserRow[]>([]);
  protected readonly message = signal<{ text: string; ok: boolean } | null>(null);

  protected readonly newUsername = signal('');
  protected readonly newPassword = signal('');
  protected readonly newRole = signal<Role>('LEITOR');
  private readonly creating = signal(false);
  protected readonly canCreate = computed(
    () => !this.creating() && this.newUsername().trim() !== '' && this.newPassword().length >= MIN_PASSWORD,
  );

  constructor() {
    this.load();
  }

  protected val(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected create(): void {
    if (!this.canCreate()) return;
    this.creating.set(true);
    this.message.set(null);
    this.api
      .createUser({ username: this.newUsername().trim(), password: this.newPassword(), role: this.newRole() })
      .subscribe({
        next: (u) => {
          this.creating.set(false);
          this.newUsername.set('');
          this.newPassword.set('');
          this.newRole.set('LEITOR');
          this.message.set({ text: `Usuário ${u.username} criado.`, ok: true });
          this.load();
        },
        error: (err: unknown) => {
          this.creating.set(false);
          this.fail(err);
        },
      });
  }

  protected toggleActive(u: AppUserRow): void {
    this.update(u, { role: u.role, active: !u.active });
  }

  protected changeRole(u: AppUserRow, role: Role): void {
    if (role !== u.role) this.update(u, { role, active: u.active });
  }

  protected resetPassword(u: AppUserRow): void {
    const pwd = this.prompt(`Nova senha para ${u.username} (mínimo ${MIN_PASSWORD} caracteres):`);
    if (pwd === null) return;
    if (pwd.length < MIN_PASSWORD) {
      this.message.set({ text: `A senha precisa ter pelo menos ${MIN_PASSWORD} caracteres.`, ok: false });
      return;
    }
    this.api.resetPassword(u.id, pwd).subscribe({
      next: () => this.message.set({ text: `Senha de ${u.username} redefinida.`, ok: true }),
      error: (err: unknown) => this.fail(err),
    });
  }

  private update(u: AppUserRow, body: { role: Role; active: boolean }): void {
    this.message.set(null);
    this.api.updateUser(u.id, body).subscribe({
      next: () => this.load(),
      error: (err: unknown) => {
        this.fail(err);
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
