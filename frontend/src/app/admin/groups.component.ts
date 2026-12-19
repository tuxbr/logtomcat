import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatTableModule } from '@angular/material/table';
import { ApiService } from '../core/api.service';
import { CONFIRM } from '../core/dialogs';
import {
  ACTION_LABEL,
  AccessGroup,
  AppUserRow,
  GRANTABLE_ACTIONS,
  GroupInput,
  Profile,
  ServerAction,
  ServerSummary,
} from '../core/models';
import { adminErrorMessage } from './admin-errors';

@Component({
  selector: 'app-groups',
  imports: [MatTableModule, MatButtonModule, MatCardModule, MatFormFieldModule, MatInputModule, MatCheckboxModule, MatSelectModule],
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

    @if (editing()) {
      <mat-card class="form">
        <mat-card-header>
          <mat-card-title>{{ editingId() === null ? 'Novo grupo' : 'Editar grupo' }}</mat-card-title>
        </mat-card-header>
        <mat-card-content>
          <mat-form-field appearance="outline">
            <mat-label>Nome</mat-label>
            <input matInput [value]="name()" (input)="name.set(val($event))" />
          </mat-form-field>
          <mat-form-field appearance="outline" class="wide">
            <mat-label>Descrição</mat-label>
            <input matInput [value]="description()" (input)="description.set(val($event))" />
          </mat-form-field>
          <div class="acoes" role="group" aria-label="Ações">
            <mat-checkbox [checked]="true" [disabled]="true">{{ label('VIEW') }} (sempre)</mat-checkbox>
            @for (a of grantable; track a) {
              <mat-checkbox [checked]="actions().includes(a)" (change)="toggleAction(a, $event.checked)">{{ label(a) }}</mat-checkbox>
            }
          </div>
          <mat-form-field appearance="outline" class="wide">
            <mat-label>Servidores</mat-label>
            <mat-select multiple [value]="serverIds()" (selectionChange)="serverIds.set($event.value)">
              @for (s of allServers(); track s.id) {
                <mat-option [value]="s.id">{{ s.name }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
          <mat-form-field appearance="outline" class="wide">
            <mat-label>Usuários</mat-label>
            <mat-select multiple [value]="userIds()" (selectionChange)="userIds.set($event.value)">
              @for (u of allUsers(); track u.id) {
                <mat-option [value]="u.id">{{ u.username }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
          <mat-form-field appearance="outline" class="wide">
            <mat-label>Perfis</mat-label>
            <mat-select multiple [value]="profileIds()" (selectionChange)="profileIds.set($event.value)">
              @for (p of selectableProfiles(); track p.id) {
                <mat-option [value]="p.id">{{ p.name }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
          <p class="dica">Administradores já veem todos os servidores.</p>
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
            <button mat-button type="button" (click)="toggleActive(g)">{{ g.active ? 'Desativar' : 'Ativar' }}</button>
            <button mat-button type="button" (click)="startEdit(g)">Editar</button>
            <button mat-button type="button" (click)="remove(g)">Excluir</button>
          </td>
        </ng-container>
        <tr mat-header-row *matHeaderRowDef="columns"></tr>
        <tr mat-row *matRowDef="let row; columns: columns" [class.inativo]="!row.active"></tr>
      </table>
    </div>
  `,
  styles: `
    header { display: flex; align-items: center; justify-content: space-between; }
    .form { margin-bottom: 16px; }
    mat-card-content { display: flex; flex-wrap: wrap; gap: 8px; padding-top: 12px; }
    .wide { width: 360px; }
    .acoes { display: flex; flex-wrap: wrap; align-items: center; width: 100%; }
    .dica { width: 100%; margin: 0; color: var(--mat-sys-on-surface-variant); }
    .msg { background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); padding: 6px 10px; border-radius: 4px; }
    .buttons { white-space: nowrap; text-align: right; }
    tr.inativo td:not(.buttons) { color: var(--mat-sys-on-surface-variant); }
  `,
})
export class GroupsComponent {
  private readonly api = inject(ApiService);
  private readonly confirm = inject(CONFIRM);

  protected readonly columns = ['name', 'actions', 'servers', 'users', 'profiles', 'active', 'buttons'];
  protected readonly grantable = GRANTABLE_ACTIONS;
  protected readonly groups = signal<AccessGroup[]>([]);
  protected readonly allServers = signal<ServerSummary[]>([]);
  protected readonly allUsers = signal<AppUserRow[]>([]);
  protected readonly message = signal<string | null>(null);

  protected readonly editing = signal(false);
  /** null = novo grupo. */
  protected readonly editingId = signal<number | null>(null);
  protected readonly name = signal('');
  protected readonly description = signal('');
  protected readonly actions = signal<ServerAction[]>([]);
  protected readonly serverIds = signal<number[]>([]);
  protected readonly userIds = signal<number[]>([]);
  protected readonly profileIds = signal<number[]>([]);
  protected readonly saving = signal(false);

  protected readonly canSave = computed(() => !this.saving() && this.name().trim() !== '');
  protected readonly allProfiles = signal<Profile[]>([]);
  /** O perfil de sistema (Administrador) não é atribuível a grupos. */
  protected readonly selectableProfiles = computed(() => this.allProfiles().filter((p) => !p.system));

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

  protected label(a: ServerAction): string {
    return ACTION_LABEL[a];
  }

  /** VIEW é implícita, então a coluna sempre começa com "Ver". */
  protected actionsText(g: AccessGroup): string {
    const granted = GRANTABLE_ACTIONS.filter((a) => g.actions.includes(a));
    return ['VIEW' as ServerAction, ...granted].map((a) => ACTION_LABEL[a]).join(' · ');
  }

  protected toggleAction(a: ServerAction, on: boolean): void {
    this.actions.update((cur) => GRANTABLE_ACTIONS.filter((x) => (x === a ? on : cur.includes(x))));
  }

  protected startNew(): void {
    this.fill(null, '', '', [], [], [], []);
  }

  protected startEdit(g: AccessGroup): void {
    this.fill(
      g.id,
      g.name,
      g.description ?? '',
      g.actions.filter((a) => a !== 'VIEW'),
      g.servers.map((s) => s.id),
      g.users.map((u) => u.id),
      g.profiles.map((p) => p.id),
    );
  }

  protected cancel(): void {
    this.editing.set(false);
    this.message.set(null);
  }

  protected save(): void {
    if (!this.canSave()) return;
    const body: GroupInput = {
      name: this.name().trim(),
      actions: this.actions(),
      serverIds: this.serverIds(),
      userIds: this.userIds(),
      profileIds: this.profileIds(),
    };
    const desc = this.description().trim();
    if (desc) body.description = desc;
    const id = this.editingId();
    const call = id === null ? this.api.createGroup(body) : this.api.updateGroup(id, body);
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

  private fill(
    id: number | null,
    name: string,
    description: string,
    actions: ServerAction[],
    serverIds: number[],
    userIds: number[],
    profileIds: number[],
  ): void {
    this.editingId.set(id);
    this.name.set(name);
    this.description.set(description);
    this.actions.set(actions);
    this.serverIds.set(serverIds);
    this.userIds.set(userIds);
    this.profileIds.set(profileIds);
    this.message.set(null);
    this.editing.set(true);
  }

  private load(): void {
    this.api.listGroups().subscribe({
      next: (list) => this.groups.set(list),
      error: () => this.message.set('Não foi possível carregar os grupos.'),
    });
  }
}
