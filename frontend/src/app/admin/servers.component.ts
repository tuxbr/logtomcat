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
  GrantInput,
  Profile,
  ServerAction,
  ServerInput,
  ServerSummary,
} from '../core/models';
import { adminErrorMessage } from './admin-errors';

interface DirectRow {
  type: 'USER' | 'PROFILE';
  subjectId: number | null;
  /** Só SEARCH/STREAM/DOWNLOAD; VIEW é implícito e nunca é enviado. */
  actions: ServerAction[];
}

function toGrant(r: DirectRow): GrantInput {
  return r.type === 'USER'
    ? { userId: r.subjectId!, actions: r.actions }
    : { profileId: r.subjectId!, actions: r.actions };
}

@Component({
  selector: 'app-servers',
  imports: [
    MatTableModule,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    MatCheckboxModule,
  ],
  host: { class: 'page' },
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="page-head">
      <div>
        <h1 class="page-title">Servidores</h1>
        <p class="page-lede">Cada servidor é um Tomcat com o agente instalado. Depois de cadastrar, use Testar conexão.</p>
      </div>
      <button mat-flat-button type="button" (click)="startNew()">Novo servidor</button>
    </header>

    @if (editing()) {
      <mat-card class="form">
        <mat-card-header>
          <mat-card-title>{{ editingId() === null ? 'Novo servidor' : 'Editar servidor' }}</mat-card-title>
        </mat-card-header>
        <mat-card-content>
          <mat-form-field appearance="outline">
            <mat-label>Nome</mat-label>
            <input matInput [value]="name()" (input)="name.set(val($event))" />
          </mat-form-field>
          <mat-form-field appearance="outline" class="url">
            <mat-label>URL do agente</mat-label>
            <input matInput placeholder="http://servidor:8080/logagent" [value]="baseUrl()" (input)="baseUrl.set(val($event))" />
          </mat-form-field>
          <mat-form-field appearance="outline" class="small">
            <mat-label>Versão do Tomcat</mat-label>
            <input matInput [value]="tomcatVersion()" (input)="tomcatVersion.set(val($event))" />
          </mat-form-field>
          <mat-form-field appearance="outline">
            <mat-label>Token do agente</mat-label>
            <input matInput type="password" autocomplete="new-password" [value]="token()" (input)="token.set(val($event))" />
            @if (editingId() !== null) {
              <mat-hint>Deixe vazio para manter o token atual</mat-hint>
            }
          </mat-form-field>
          <mat-form-field appearance="outline" class="wide">
            <mat-label>Grupos</mat-label>
            <mat-select multiple [value]="groupIds()" (selectionChange)="groupIds.set($event.value)">
              @for (g of allGroups(); track g.id) {
                <mat-option [value]="g.id">{{ g.name }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
          <section class="direct" aria-label="Acesso direto">
            <h3>Acesso direto</h3>
            @for (r of rows(); track $index; let i = $index) {
              <div class="direct-row">
                <mat-form-field appearance="outline" class="type">
                  <mat-label>Tipo</mat-label>
                  <mat-select [value]="r.type" (selectionChange)="setType(i, $event.value)">
                    <mat-option value="USER">Usuário</mat-option>
                    <mat-option value="PROFILE">Perfil</mat-option>
                  </mat-select>
                </mat-form-field>
                <mat-form-field appearance="outline" class="subject">
                  <mat-label>{{ r.type === 'USER' ? 'Usuário' : 'Perfil' }}</mat-label>
                  <mat-select [value]="r.subjectId" (selectionChange)="setSubject(i, $event.value)">
                    @if (r.type === 'USER') {
                      @for (u of allUsers(); track u.id) {
                        <mat-option [value]="u.id">{{ u.username }}</mat-option>
                      }
                    } @else {
                      @for (p of selectableProfiles(); track p.id) {
                        <mat-option [value]="p.id">{{ p.name }}</mat-option>
                      }
                    }
                  </mat-select>
                </mat-form-field>
                <div class="acoes" role="group" aria-label="Ações">
                  <mat-checkbox [checked]="true" [disabled]="true">{{ label('VIEW') }} (sempre)</mat-checkbox>
                  @for (a of grantable; track a) {
                    <mat-checkbox [checked]="r.actions.includes(a)" (change)="toggleAction(i, a, $event.checked)">{{ label(a) }}</mat-checkbox>
                  }
                </div>
                <button mat-button type="button" (click)="removeRow(i)">Remover</button>
              </div>
            }
            <button mat-button type="button" (click)="addRow()">Adicionar acesso direto</button>
          </section>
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
    <table mat-table [dataSource]="servers()">
      <ng-container matColumnDef="status">
        <th mat-header-cell *matHeaderCellDef>Status</th>
        <td mat-cell *matCellDef="let s">
          <span class="dot" [class.online]="s.status === 'ONLINE'"></span>
          {{ s.status === 'ONLINE' ? 'Online' : 'Offline' }}
        </td>
      </ng-container>
      <ng-container matColumnDef="name">
        <th mat-header-cell *matHeaderCellDef>Nome</th>
        <td mat-cell *matCellDef="let s">{{ s.name }}</td>
      </ng-container>
      <ng-container matColumnDef="baseUrl">
        <th mat-header-cell *matHeaderCellDef>URL</th>
        <td mat-cell *matCellDef="let s">{{ s.baseUrl }}</td>
      </ng-container>
      <ng-container matColumnDef="tomcatVersion">
        <th mat-header-cell *matHeaderCellDef>Tomcat</th>
        <td mat-cell *matCellDef="let s">{{ s.tomcatVersion }}</td>
      </ng-container>
      <ng-container matColumnDef="groups">
        <th mat-header-cell *matHeaderCellDef>Grupos</th>
        <td mat-cell *matCellDef="let s">{{ s.groups?.length ?? 0 }}</td>
      </ng-container>
      <ng-container matColumnDef="grants">
        <th mat-header-cell *matHeaderCellDef>Diretos</th>
        <td mat-cell *matCellDef="let s">{{ s.grants?.length ?? 0 }}</td>
      </ng-container>
      <ng-container matColumnDef="test">
        <th mat-header-cell *matHeaderCellDef>Conexão</th>
        <td mat-cell *matCellDef="let s">{{ testResults()[s.id] }}</td>
      </ng-container>
      <ng-container matColumnDef="actions">
        <th mat-header-cell *matHeaderCellDef></th>
        <td mat-cell *matCellDef="let s" class="actions">
          <button mat-button type="button" (click)="test(s)">Testar conexão</button>
          <button mat-button type="button" (click)="startEdit(s)">Editar</button>
          <button mat-button type="button" (click)="remove(s)">Excluir</button>
        </td>
      </ng-container>
      <tr mat-header-row *matHeaderRowDef="columns"></tr>
      <tr mat-row *matRowDef="let row; columns: columns"></tr>
    </table>
    </div>
  `,
  styles: `
    header { display: flex; align-items: center; justify-content: space-between; }
    .form { margin-bottom: 16px; }
    mat-card-content { display: flex; flex-wrap: wrap; gap: 8px; padding-top: 12px; }
    .url { width: 360px; }
    .small { width: 190px; }
    .wide { width: 100%; }
    .direct { width: 100%; }
    .direct h3 { margin: 8px 0; }
    .direct-row { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
    .type { width: 140px; }
    .subject { width: 240px; }
    .acoes { display: flex; flex-wrap: wrap; align-items: center; }
    .msg { background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); padding: 6px 10px; border-radius: 4px; }
    .dot { display: inline-block; width: 9px; height: 9px; border-radius: 50%; margin-right: 6px; background: #9e9e9e; }
    .dot.online { background: #2e7d32; }
    .actions { white-space: nowrap; text-align: right; }
  `,
})
export class ServersComponent {
  private readonly api = inject(ApiService);
  private readonly confirm = inject(CONFIRM);

  protected readonly columns = ['status', 'name', 'baseUrl', 'tomcatVersion', 'groups', 'grants', 'test', 'actions'];
  protected readonly servers = signal<ServerSummary[]>([]);
  protected readonly testResults = signal<Record<number, string>>({});
  protected readonly message = signal<string | null>(null);

  protected readonly editing = signal(false);
  /** null = novo servidor. */
  protected readonly editingId = signal<number | null>(null);
  protected readonly name = signal('');
  protected readonly baseUrl = signal('');
  protected readonly tomcatVersion = signal('');
  protected readonly token = signal('');
  protected readonly groupIds = signal<number[]>([]);
  protected readonly rows = signal<DirectRow[]>([]);
  protected readonly allGroups = signal<AccessGroup[]>([]);
  protected readonly allUsers = signal<AppUserRow[]>([]);
  private readonly allProfiles = signal<Profile[]>([]);
  /** O perfil de sistema (Administrador) já vê tudo; não é oferecido. */
  protected readonly selectableProfiles = computed(() => this.allProfiles().filter((p) => !p.system));
  protected readonly grantable = GRANTABLE_ACTIONS;
  protected readonly saving = signal(false);

  protected readonly canSave = computed(
    () =>
      !this.saving() &&
      this.rows().every((r) => r.subjectId !== null) &&
      this.name().trim() !== '' &&
      this.baseUrl().trim() !== '' &&
      (this.editingId() !== null || this.token().trim() !== ''),
  );

  constructor() {
    this.load();
    this.api.listGroups().subscribe({
      next: (l) => this.allGroups.set(l),
      error: () => this.message.set('Não foi possível carregar os grupos.'),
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

  protected label(a: ServerAction): string {
    return ACTION_LABEL[a];
  }

  protected addRow(): void {
    this.rows.update((l) => [...l, { type: 'USER', subjectId: null, actions: [] }]);
  }

  protected removeRow(i: number): void {
    this.rows.update((l) => l.filter((_, k) => k !== i));
  }

  protected setType(i: number, type: DirectRow['type']): void {
    this.patchRow(i, (r) => (r.type === type ? r : { ...r, type, subjectId: null }));
  }

  protected setSubject(i: number, id: number): void {
    this.patchRow(i, (r) => ({ ...r, subjectId: id }));
  }

  protected toggleAction(i: number, a: ServerAction, on: boolean): void {
    this.patchRow(i, (r) => ({
      ...r,
      actions: on ? (r.actions.includes(a) ? r.actions : [...r.actions, a]) : r.actions.filter((x) => x !== a),
    }));
  }

  private patchRow(i: number, fn: (r: DirectRow) => DirectRow): void {
    this.rows.update((l) => l.map((r, k) => (k === i ? fn(r) : r)));
  }

  protected val(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected startNew(): void {
    this.fill(null, '', '', '');
  }

  protected startEdit(s: ServerSummary): void {
    this.fill(s.id, s.name, s.baseUrl, s.tomcatVersion ?? '');
    this.groupIds.set((s.groups ?? []).map((g) => g.id));
    this.rows.set(
      (s.grants ?? []).map((g) => ({
        type: g.user ? 'USER' : 'PROFILE',
        subjectId: (g.user ?? g.profile)?.id ?? null,
        actions: g.actions.filter((x) => GRANTABLE_ACTIONS.includes(x)),
      })),
    );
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
      tomcatVersion: this.tomcatVersion().trim(),
      token: this.token().trim(),
      groupIds: this.groupIds(),
      grants: this.rows().map(toGrant),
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

  protected test(s: ServerSummary): void {
    this.setTestResult(s.id, 'Testando…');
    this.api.testServer(s.id).subscribe({
      next: (r) =>
        this.setTestResult(s.id, r.ok ? `OK: ${r.info?.serverInfo ?? 'agente respondeu'}` : `Falhou: ${r.error ?? 'erro'}`),
      error: () => this.setTestResult(s.id, 'Falhou: erro ao testar'),
    });
  }

  protected remove(s: ServerSummary): void {
    if (!this.confirm(`Excluir o servidor ${s.name}?`)) return;
    this.api.deleteServer(s.id).subscribe({
      next: () => this.load(),
      error: (err: unknown) => this.message.set(adminErrorMessage(err)),
    });
  }

  private fill(id: number | null, name: string, baseUrl: string, version: string): void {
    this.editingId.set(id);
    this.name.set(name);
    this.baseUrl.set(baseUrl);
    this.tomcatVersion.set(version);
    this.token.set('');
    this.groupIds.set([]);
    this.rows.set([]);
    this.message.set(null);
    this.editing.set(true);
  }

  private setTestResult(id: number, text: string): void {
    this.testResults.update((m) => ({ ...m, [id]: text }));
  }

  private load(): void {
    this.api.listServers().subscribe({
      next: (list) => this.servers.set(list),
      error: () => this.message.set('Não foi possível carregar os servidores.'),
    });
  }
}
