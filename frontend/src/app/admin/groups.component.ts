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
          @for (s of dockerSelected(); track s.id) {
            <section class="containers" [attr.aria-label]="'Containers de ' + s.name">
              <div class="containers-head">
                <strong>{{ s.name }}</strong>
                <mat-form-field appearance="outline" class="small">
                  <mat-label>Containers</mat-label>
                  <mat-select [value]="modeOf(s.id)" (selectionChange)="setMode(s.id, $event.value)">
                    <mat-option value="ALL">Todos os containers</mat-option>
                    <mat-option value="CHOOSE">Escolher</mat-option>
                  </mat-select>
                </mat-form-field>
              </div>
              @if (modeOf(s.id) === 'CHOOSE') {
                @if (fileErrors()[s.id]) {
                  <p class="aviso" role="status">Agente fora do ar: não foi possível listar os containers. Digite o nome para adicionar.</p>
                }
                <div class="acoes">
                  @for (f of optionsOf(s.id); track f.name) {
                    <mat-checkbox [checked]="f.chosen" (change)="toggleFile(s.id, f.name, $event.checked)">
                      {{ f.name }}@if (f.missing) { <em> (não encontrado no agente)</em> }
                    </mat-checkbox>
                  }
                </div>
                <div class="adicionar">
                  <mat-form-field appearance="outline" class="small">
                    <mat-label>Nome do container</mat-label>
                    <input matInput #novo [attr.aria-label]="'Nome do container de ' + s.name"
                      (keydown.enter)="addFile(s.id, novo.value); novo.value = ''; $event.preventDefault()" />
                  </mat-form-field>
                  <button mat-button type="button" (click)="addFile(s.id, novo.value); novo.value = ''">Adicionar</button>
                </div>
                @if (chosenCount(s.id) === 0) {
                  <p class="aviso">Escolha ao menos um container, ou volte para "Todos os containers".</p>
                }
              }
            </section>
          }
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
    .containers { width: 100%; border-left: 3px solid var(--mat-sys-outline-variant); padding-left: 12px; }
    .containers-head { display: flex; align-items: center; gap: 12px; }
    .small { width: 220px; }
    .adicionar { display: flex; align-items: center; gap: 8px; }
    .aviso { margin: 0 0 8px; color: var(--mat-sys-on-surface-variant); }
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
  /** Por servidor Docker: null = todos os containers; lista = só esses. Servidor ausente = todos. */
  protected readonly serverFiles = signal<Record<number, string[] | null>>({});
  /** Containers que o agente listou, por servidor. */
  protected readonly listed = signal<Record<number, string[]>>({});
  /** Servidores cuja listagem falhou (agente fora do ar). */
  protected readonly fileErrors = signal<Record<number, boolean>>({});

  protected readonly dockerSelected = computed(() =>
    this.allServers().filter((s) => s.type === 'DOCKER' && this.serverIds().includes(s.id)),
  );
  protected readonly canSave = computed(
    () =>
      !this.saving() &&
      this.name().trim() !== '' &&
      // Escolher sem nenhum container viraria "todos" no backend: não deixa salvar.
      this.dockerSelected().every((s) => this.serverFiles()[s.id] == null || this.serverFiles()[s.id]!.length > 0),
  );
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
    this.fill(null, '', '', [], [], [], [], {});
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
      g.serverFiles ?? {},
    );
    for (const id of Object.keys(g.serverFiles ?? {})) this.loadFiles(Number(id));
  }

  protected modeOf(serverId: number): 'ALL' | 'CHOOSE' {
    return this.serverFiles()[serverId] == null ? 'ALL' : 'CHOOSE';
  }

  protected setMode(serverId: number, mode: 'ALL' | 'CHOOSE'): void {
    if (mode === 'ALL') {
      this.serverFiles.update((m) => ({ ...m, [serverId]: null }));
      return;
    }
    this.serverFiles.update((m) => ({ ...m, [serverId]: m[serverId] ?? [] }));
    this.loadFiles(serverId);
  }

  protected chosenCount(serverId: number): number {
    return this.serverFiles()[serverId]?.length ?? 0;
  }

  /** Containers do agente mais os gravados; os gravados que o agente não listou ficam marcados como ausentes. */
  protected optionsOf(serverId: number): { name: string; chosen: boolean; missing: boolean }[] {
    const chosen = this.serverFiles()[serverId] ?? [];
    const listed = this.listed()[serverId] ?? [];
    const known = this.fileErrors()[serverId] === false || serverId in this.listed();
    const names = [...listed, ...chosen.filter((c) => !listed.includes(c))];
    return names.map((name) => ({
      name,
      chosen: chosen.includes(name),
      missing: known && !listed.includes(name),
    }));
  }

  protected toggleFile(serverId: number, name: string, on: boolean): void {
    this.serverFiles.update((m) => {
      const cur = (m[serverId] ?? []).filter((n) => n !== name);
      return { ...m, [serverId]: on ? [...cur, name] : cur };
    });
  }

  protected addFile(serverId: number, raw: string): void {
    const name = raw.trim();
    if (!name) return;
    if (name.length > 100) {
      this.message.set('O nome do container deve ter no máximo 100 caracteres.');
      return;
    }
    this.message.set(null);
    this.serverFiles.update((m) => {
      const cur = m[serverId] ?? [];
      return { ...m, [serverId]: cur.includes(name) ? cur : [...cur, name] };
    });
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
      serverFiles: this.serverFilesBody(),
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
    serverFiles: Record<number, string[]>,
  ): void {
    this.editingId.set(id);
    this.name.set(name);
    this.description.set(description);
    this.actions.set(actions);
    this.serverIds.set(serverIds);
    this.userIds.set(userIds);
    this.profileIds.set(profileIds);
    this.serverFiles.set({ ...serverFiles });
    this.listed.set({});
    this.fileErrors.set({});
    this.message.set(null);
    this.editing.set(true);
  }

  /** Só servidores selecionados e não Tomcat, com lista não vazia. Sempre enviado, senão o PUT apaga as restrições. */
  private serverFilesBody(): Record<number, string[]> {
    const out: Record<number, string[]> = {};
    for (const id of this.serverIds()) {
      const files = this.serverFiles()[id];
      const server = this.allServers().find((s) => s.id === id);
      if (files && files.length > 0 && server?.type !== 'TOMCAT') out[id] = [...files];
    }
    return out;
  }

  private loadFiles(serverId: number): void {
    this.api.listFiles(serverId).subscribe({
      next: (l) => {
        this.listed.update((m) => ({ ...m, [serverId]: l.map((f) => f.name) }));
        this.fileErrors.update((m) => ({ ...m, [serverId]: false }));
      },
      error: () => this.fileErrors.update((m) => ({ ...m, [serverId]: true })),
    });
  }

  private load(): void {
    this.api.listGroups().subscribe({
      next: (list) => this.groups.set(list),
      error: () => this.message.set('Não foi possível carregar os grupos.'),
    });
  }
}
