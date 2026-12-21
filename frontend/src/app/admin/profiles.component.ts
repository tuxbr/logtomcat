import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatMenuModule } from '@angular/material/menu';
import { MatTableModule } from '@angular/material/table';
import { ApiService } from '../core/api.service';
import { CONFIRM } from '../core/dialogs';
import { Profile, ProfileInput } from '../core/models';
import { adminErrorMessage } from './admin-errors';

@Component({
  selector: 'app-profiles',
  imports: [MatTableModule, MatButtonModule, MatCardModule, MatFormFieldModule, MatInputModule, MatMenuModule],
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

    @if (editing()) {
      <mat-card class="form">
        <mat-card-header>
          <mat-card-title>{{ editingId() === null ? 'Novo perfil' : 'Editar perfil' }}</mat-card-title>
        </mat-card-header>
        <mat-card-content>
          <mat-form-field appearance="outline">
            <mat-label>Nome</mat-label>
            <input matInput [value]="name()" [disabled]="nameLocked()" (input)="name.set(val($event))" />
          </mat-form-field>
          <mat-form-field appearance="outline" class="wide">
            <mat-label>Descrição</mat-label>
            <input matInput [value]="description()" (input)="description.set(val($event))" />
          </mat-form-field>
        </mat-card-content>
        <mat-card-actions>
          <button mat-flat-button type="button" (click)="save()" [disabled]="!canSave()">Salvar</button>
          <button mat-button type="button" (click)="cancel()">Cancelar</button>
        </mat-card-actions>
      </mat-card>
    }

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
    header { display: flex; align-items: center; justify-content: space-between; }
    .form { margin-bottom: 16px; }
    mat-card-content { display: flex; flex-wrap: wrap; gap: 8px; padding-top: 12px; }
    .wide { width: 360px; }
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
  private readonly confirm = inject(CONFIRM);

  protected readonly columns = ['name', 'description', 'users', 'active', 'buttons'];
  protected readonly profiles = signal<Profile[]>([]);
  protected readonly message = signal<string | null>(null);

  protected readonly editing = signal(false);
  /** null = novo perfil. */
  protected readonly editingId = signal<number | null>(null);
  /** O perfil de sistema só aceita edição da descrição. */
  protected readonly nameLocked = signal(false);
  protected readonly name = signal('');
  protected readonly description = signal('');
  protected readonly saving = signal(false);

  protected readonly canSave = computed(() => !this.saving() && this.name().trim() !== '');

  constructor() {
    this.load();
  }

  protected val(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected startNew(): void {
    this.fill(null, '', '', false);
  }

  protected startEdit(p: Profile): void {
    this.fill(p.id, p.name, p.description ?? '', p.system);
  }

  protected cancel(): void {
    this.editing.set(false);
    this.message.set(null);
  }

  protected save(): void {
    if (!this.canSave()) return;
    const body: ProfileInput = { name: this.name().trim() };
    const desc = this.description().trim();
    if (desc) body.description = desc;
    const id = this.editingId();
    const call = id === null ? this.api.createProfile(body) : this.api.updateProfile(id, body);
    this.saving.set(true);
    this.message.set(null);
    call.subscribe({
      next: () => {
        this.saving.set(false);
        this.editing.set(false);
        this.load();
      },
      error: (err: unknown) => {
        this.saving.set(false);
        this.message.set(adminErrorMessage(err));
      },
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

  private fill(id: number | null, name: string, description: string, nameLocked: boolean): void {
    this.editingId.set(id);
    this.name.set(name);
    this.description.set(description);
    this.nameLocked.set(nameLocked);
    this.message.set(null);
    this.editing.set(true);
  }

  private load(): void {
    this.api.listProfiles().subscribe({
      next: (list) => this.profiles.set(list),
      error: () => this.message.set('Não foi possível carregar os perfis.'),
    });
  }
}
