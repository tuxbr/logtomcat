import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatExpansionModule } from '@angular/material/expansion';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { ApiService } from '../core/api.service';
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

/** A partir disso a lista de containers ganha um campo de filtro. */
const FILTER_FROM = 8;

interface ContainerOption {
  name: string;
  hidden: boolean;
  /** Gravado como oculto, mas o agente não listou. */
  missing: boolean;
  /** Entrada com * ou ?: oculta todo container que casar. */
  mask: boolean;
  /** Máscara gravada que já oculta este container (a caixa fica marcada e travada). */
  byMask: string | null;
  /** Só para máscaras: quantos containers listados ela oculta. */
  matches: number;
}

/** Mesmo casamento do backend (FileMask): * = qualquer sequência, ? = um caractere; diferencia maiúsculas. */
export function isMask(name: string): boolean {
  return name.includes('*') || name.includes('?');
}

export function maskMatches(mask: string, name: string): boolean {
  const re = mask.replace(/[.+^${}()|[\]\\]/g, '\\$&').replace(/\*/g, '.*').replace(/\?/g, '.');
  return new RegExp(`^${re}$`, 's').test(name);
}

export interface GroupDialogData {
  /** null = novo grupo. */
  group: AccessGroup | null;
  servers: ServerSummary[];
  users: AppUserRow[];
  profiles: Profile[];
}

/** Modal de criação e edição de grupo de acesso. */
@Component({
  selector: 'app-group-dialog',
  imports: [
    MatDialogModule,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatCheckboxModule,
    MatExpansionModule,
    MatSelectModule,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ formTitle }}</h2>
    <form class="editor" (submit)="save(); $event.preventDefault()" [attr.aria-label]="formTitle">
      <mat-dialog-content class="body">
        <section class="block">
          <div class="block-label">
            <h3>Identificação</h3>
          </div>
          <div class="block-body two">
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>Nome</mat-label>
              <input matInput required maxlength="100" [value]="name()" (input)="name.set(val($event))" />
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>Descrição</mat-label>
              <input matInput maxlength="500" [value]="description()" (input)="description.set(val($event))" />
            </mat-form-field>
          </div>
        </section>

        <section class="block">
          <div class="block-label">
            <h3>Ações</h3>
            <p>Ver o log é sempre permitido.</p>
          </div>
          <div class="block-body acoes" role="group" aria-label="Ações">
            <mat-checkbox [checked]="true" [disabled]="true">{{ label('VIEW') }}</mat-checkbox>
            @for (a of grantable; track a) {
              <mat-checkbox [checked]="actions().includes(a)" (change)="toggleAction(a, $event.checked)">{{ label(a) }}</mat-checkbox>
            }
          </div>
        </section>

        <section class="block">
          <div class="block-label">
            <h3>Servidores</h3>
            <p>Nos servidores Docker, marque os containers que o grupo não deve ver. Containers novos ficam visíveis.</p>
          </div>
          <div class="block-body">
            <mat-form-field appearance="outline" subscriptSizing="dynamic" class="full">
              <mat-label>Servidores</mat-label>
              <mat-select multiple [value]="serverIds()" (selectionChange)="setServers($event.value)">
                @for (s of allServers; track s.id) {
                  <mat-option [value]="s.id">{{ s.name }}{{ s.active === false ? ' (desativado)' : '' }}</mat-option>
                }
              </mat-select>
            </mat-form-field>

            @if (dockerSelected().length > 0) {
              <mat-accordion multi class="dockers">
                @for (s of dockerSelected(); track s.id) {
                  <mat-expansion-panel class="docker" [attr.aria-label]="'Containers de ' + s.name"
                    [expanded]="isOpen(s.id)" (opened)="setOpen(s.id, true)" (closed)="setOpen(s.id, false)">
                    <mat-expansion-panel-header>
                      <mat-panel-title>{{ s.name }}</mat-panel-title>
                      <mat-panel-description class="resumo">{{ summaryOf(s.id) }}</mat-panel-description>
                    </mat-expansion-panel-header>

                    <div class="docker-body">
                      @if (hiddenCount(s.id) > 0) {
                        <div class="docker-acoes">
                          <button mat-button type="button" (click)="showAll(s.id)">Mostrar todos</button>
                        </div>
                      }

                      @if (fileErrors()[s.id]) {
                        <p class="aviso" role="status">Agente fora do ar: não foi possível listar os containers. Digite o nome para ocultar.</p>
                      } @else if (!(s.id in listed())) {
                        <p class="aviso" role="status">Carregando containers…</p>
                      }

                      @if (optionsOf(s.id).length >= filterFrom) {
                        <mat-form-field appearance="outline" subscriptSizing="dynamic" class="filtro">
                          <mat-label>Filtrar containers</mat-label>
                          <input matInput [value]="filterOf(s.id)" (input)="setFilter(s.id, val($event))" />
                        </mat-form-field>
                      }

                      @if (visibleOptionsOf(s.id); as opts) {
                        @if (opts.length > 0) {
                          <ul class="lista" role="group" [attr.aria-label]="'Ocultar containers de ' + s.name">
                            @for (f of opts; track f.name) {
                              <li [class.oculto]="f.hidden || f.byMask" [class.mascara]="f.mask">
                                <mat-checkbox [checked]="f.hidden || !!f.byMask" [disabled]="!!f.byMask"
                                  (change)="toggleFile(s.id, f.name, $event.checked)" [attr.title]="f.name">
                                  <span class="nome">{{ f.name }}</span>
                                  @if (f.mask) {
                                    <em class="ausente">máscara · {{ f.matches === 1 ? '1 container' : f.matches + ' containers' }}</em>
                                  } @else if (f.byMask) {
                                    <em class="ausente">(oculto por {{ f.byMask }})</em>
                                  } @else if (f.missing) {
                                    <em class="ausente">(não encontrado no agente)</em>
                                  }
                                </mat-checkbox>
                              </li>
                            }
                          </ul>
                        } @else if (filterOf(s.id)) {
                          <p class="aviso">Nenhum container com esse nome.</p>
                        }
                      }

                      <div class="adicionar">
                        <mat-form-field appearance="outline" subscriptSizing="dynamic">
                          <mat-label>Ocultar container ou máscara</mat-label>
                          <input matInput #novo [attr.aria-label]="'Nome do container de ' + s.name"
                            (keydown.enter)="addFile(s.id, novo.value); novo.value = ''; $event.preventDefault()" />
                          <mat-hint>Use * para vários: pgadmin* oculta todos que começam com pgadmin</mat-hint>
                        </mat-form-field>
                        <button mat-stroked-button type="button" (click)="addFile(s.id, novo.value); novo.value = ''">Ocultar</button>
                      </div>
                    </div>
                  </mat-expansion-panel>
                }
              </mat-accordion>
            }
          </div>
        </section>

        <section class="block">
          <div class="block-label">
            <h3>Membros</h3>
            <p>Administradores já veem todos os servidores.</p>
          </div>
          <div class="block-body two">
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>Usuários</mat-label>
              <mat-select multiple [value]="userIds()" (selectionChange)="userIds.set($event.value)">
                @for (u of allUsers; track u.id) {
                  <mat-option [value]="u.id">{{ u.fullName }}</mat-option>
                }
              </mat-select>
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>Perfis</mat-label>
              <mat-select multiple [value]="profileIds()" (selectionChange)="profileIds.set($event.value)">
                @for (p of selectableProfiles; track p.id) {
                  <mat-option [value]="p.id">{{ p.description || p.name }}{{ p.active ? '' : ' (inativo)' }}</mat-option>
                }
              </mat-select>
            </mat-form-field>
          </div>
        </section>

        @if (message(); as msg) {
          <p class="msg" role="alert">{{ msg }}</p>
        }
      </mat-dialog-content>

      <mat-dialog-actions align="end" class="editor-actions">
        <button mat-button type="button" [disabled]="saving()" (click)="cancel()">Cancelar</button>
        <button mat-flat-button type="submit" [disabled]="!canSave()">Salvar</button>
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    .mat-mdc-dialog-content.body { padding: 0; max-height: 75vh; }

    .block { display: grid; grid-template-columns: 220px minmax(0, 1fr); gap: 24px; padding: 20px 24px; border-top: 1px solid var(--lt-line); }
    .block-label h3 { margin: 6px 0 4px; font-size: 0.95rem; font-weight: 600; color: var(--lt-ink); }
    .block-label p { margin: 0; color: var(--lt-ink-soft); font-size: 0.85rem; line-height: 1.4; }
    .block-body { display: flex; flex-direction: column; gap: 14px; min-width: 0; }
    .block-body.two { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 2fr); align-self: start; align-items: start; gap: 14px; }
    .block-body.acoes { flex-direction: row; flex-wrap: wrap; gap: 4px 20px; align-items: center; }

    .dockers { display: flex; flex-direction: column; gap: 10px; }
    .docker.mat-expansion-panel { border: 1px solid var(--lt-line); border-radius: 8px; background: var(--lt-field); box-shadow: none; margin: 0; }
    .docker mat-panel-title { font-weight: 620; flex-grow: 0; white-space: nowrap; }
    .resumo { color: var(--lt-ink-soft); font-size: 0.85rem; }
    .docker-body { display: flex; flex-direction: column; gap: 10px; }
    .docker-acoes { display: flex; justify-content: flex-end; margin-top: -6px; }
    .filtro { width: 100%; max-width: 320px; }

    .lista { list-style: none; margin: 0; padding: 0; display: grid; grid-template-columns: repeat(auto-fill, minmax(220px, 1fr)); gap: 2px 12px; }
    .lista li { min-width: 0; border-radius: 6px; }
    .lista li:hover { background: var(--mat-sys-surface-container); }
    .lista mat-checkbox { display: block; }
    .lista ::ng-deep .mdc-form-field { width: 100%; }
    .lista ::ng-deep .mdc-label { min-width: 0; overflow: hidden; }
    .nome { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-family: var(--lt-mono); font-size: 0.82rem; }
    .lista li.oculto .nome { color: var(--lt-ink-soft); text-decoration: line-through; }
    .ausente { display: block; font-size: 0.75rem; color: var(--lt-ink-soft); }

    .lista li.mascara .nome { font-weight: 600; }
    .adicionar { display: flex; flex-wrap: wrap; align-items: flex-start; gap: 8px; }
    .adicionar mat-form-field { flex: 1 1 220px; max-width: 320px; }
    .adicionar button { margin-top: 8px; }
    .aviso { margin: 0; color: var(--lt-ink-soft); font-size: 0.85rem; }

    .msg { margin: 0 24px 16px; background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); padding: 8px 12px; border-radius: 6px; }
    .editor-actions { padding: 14px 24px; border-top: 1px solid var(--lt-line); background: var(--mat-sys-surface-container); }

    @media (max-width: 760px) {
      .block { grid-template-columns: 1fr; gap: 10px; }
      .block-body.two { grid-template-columns: 1fr; }
    }
  `,
})
export class GroupDialogComponent {
  private readonly data = inject<GroupDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<GroupDialogComponent, AccessGroup>>(MatDialogRef);
  private readonly api = inject(ApiService);

  protected readonly grantable = GRANTABLE_ACTIONS;
  protected readonly filterFrom = FILTER_FROM;
  protected readonly allServers = this.data.servers;
  protected readonly allUsers = this.data.users;
  /** O perfil de sistema (Administrador) não é atribuível a grupos. */
  protected readonly selectableProfiles = this.data.profiles.filter((p) => !p.system);

  private readonly editingId = this.data.group?.id ?? null;
  protected readonly formTitle = this.editingId === null ? 'Novo grupo' : 'Editar grupo';
  protected readonly name = signal(this.data.group?.name ?? '');
  protected readonly description = signal(this.data.group?.description ?? '');
  protected readonly actions = signal<ServerAction[]>(
    this.data.group ? this.data.group.actions.filter((a) => a !== 'VIEW') : [],
  );
  protected readonly serverIds = signal<number[]>(this.data.group?.servers.map((s) => s.id) ?? []);
  protected readonly userIds = signal<number[]>(this.data.group?.users.map((u) => u.id) ?? []);
  protected readonly profileIds = signal<number[]>(this.data.group?.profiles.map((p) => p.id) ?? []);
  protected readonly saving = signal(false);
  protected readonly message = signal<string | null>(null);
  /** Por servidor Docker, os containers que o grupo não vê. Ausente ou vazio = vê todos. */
  protected readonly hiddenFiles = signal<Record<number, string[]>>({ ...(this.data.group?.hiddenFiles ?? {}) });
  /** Containers que o agente listou, por servidor. */
  protected readonly listed = signal<Record<number, string[]>>({});
  /** Servidores cuja listagem falhou (agente fora do ar). */
  protected readonly fileErrors = signal<Record<number, boolean>>({});
  /** Texto do filtro de containers, por servidor. */
  protected readonly filters = signal<Record<number, string>>({});
  /** Servidores Docker com o painel de containers aberto. */
  protected readonly opened = signal<ReadonlySet<number>>(new Set());

  protected readonly dockerSelected = computed(() =>
    this.allServers.filter((s) => s.type === 'DOCKER' && this.serverIds().includes(s.id)),
  );
  protected readonly canSave = computed(() => !this.saving() && this.name().trim() !== '');

  constructor() {
    if (this.data.group) {
      // Com um só Docker o painel já vem aberto; com vários, fechados para o modal não ficar longo.
      const docker = this.dockerSelected();
      this.opened.set(new Set(docker.length === 1 ? [docker[0].id] : []));
      this.loadDockerFiles();
    }
  }

  protected val(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected label(a: ServerAction): string {
    return ACTION_LABEL[a];
  }

  protected toggleAction(a: ServerAction, on: boolean): void {
    this.actions.update((cur) => GRANTABLE_ACTIONS.filter((x) => (x === a ? on : cur.includes(x))));
  }

  /** Troca os servidores, abre o painel dos Docker que acabaram de entrar e lista os containers deles. */
  protected setServers(ids: number[]): void {
    const before = this.serverIds();
    this.serverIds.set(ids);
    const added = this.dockerSelected().filter((s) => !before.includes(s.id));
    if (added.length > 0) this.opened.update((cur) => new Set([...cur, ...added.map((s) => s.id)]));
    this.loadDockerFiles();
  }

  protected isOpen(serverId: number): boolean {
    return this.opened().has(serverId);
  }

  protected setOpen(serverId: number, open: boolean): void {
    if (this.isOpen(serverId) === open) return;
    this.opened.update((cur) => {
      const next = new Set(cur);
      if (open) next.add(serverId);
      else next.delete(serverId);
      return next;
    });
  }

  protected hiddenCount(serverId: number): number {
    return this.hiddenFiles()[serverId]?.length ?? 0;
  }

  protected summaryOf(serverId: number): string {
    if (this.hiddenCount(serverId) === 0) return 'Vê todos os containers';
    const opts = this.optionsOf(serverId);
    const hidden = opts.filter((o) => !o.mask && (o.hidden || o.byMask)).length;
    const masks = opts.filter((o) => o.mask).length;
    const parts = [hidden === 1 ? '1 container oculto' : `${hidden} containers ocultos`];
    if (masks > 0) parts.push(masks === 1 ? '1 máscara' : `${masks} máscaras`);
    return parts.join(' · ');
  }

  /** Containers do agente mais os ocultos gravados; os gravados que o agente não listou ficam marcados como ausentes. */
  protected optionsOf(serverId: number): ContainerOption[] {
    const hidden = this.hiddenFiles()[serverId] ?? [];
    const listed = this.listed()[serverId] ?? [];
    const known = serverId in this.listed();
    const masks = hidden.filter(isMask);
    const maskOpts = masks.map((name) => ({
      name,
      hidden: true,
      missing: false,
      mask: true,
      byMask: null,
      matches: listed.filter((l) => maskMatches(name, l)).length,
    }));
    const names = [...listed, ...hidden.filter((h) => !isMask(h) && !listed.includes(h))];
    return [
      ...maskOpts,
      ...names.map((name) => ({
        name,
        hidden: hidden.includes(name),
        missing: known && !listed.includes(name),
        mask: false,
        byMask: masks.find((m) => maskMatches(m, name)) ?? null,
        matches: 0,
      })),
    ];
  }

  protected visibleOptionsOf(serverId: number): ContainerOption[] {
    const term = this.filterOf(serverId).trim().toLowerCase();
    const all = this.optionsOf(serverId);
    return term ? all.filter((o) => o.name.toLowerCase().includes(term)) : all;
  }

  protected filterOf(serverId: number): string {
    return this.filters()[serverId] ?? '';
  }

  protected setFilter(serverId: number, text: string): void {
    this.filters.update((m) => ({ ...m, [serverId]: text }));
  }

  protected toggleFile(serverId: number, name: string, hide: boolean): void {
    this.hiddenFiles.update((m) => {
      const cur = (m[serverId] ?? []).filter((n) => n !== name);
      return { ...m, [serverId]: hide ? [...cur, name] : cur };
    });
  }

  protected showAll(serverId: number): void {
    this.hiddenFiles.update((m) => ({ ...m, [serverId]: [] }));
  }

  protected addFile(serverId: number, raw: string): void {
    const name = raw.trim();
    if (!name) return;
    if (name.length > 100) {
      this.message.set('O nome do container deve ter no máximo 100 caracteres.');
      return;
    }
    this.message.set(null);
    this.hiddenFiles.update((m) => {
      const cur = m[serverId] ?? [];
      return { ...m, [serverId]: cur.includes(name) ? cur : [...cur, name] };
    });
  }

  protected cancel(): void {
    if (this.saving()) return;
    this.ref.close(undefined);
  }

  protected save(): void {
    if (!this.canSave()) return;
    const body: GroupInput = {
      name: this.name().trim(),
      actions: this.actions(),
      serverIds: this.serverIds(),
      userIds: this.userIds(),
      profileIds: this.profileIds(),
      hiddenFiles: this.hiddenFilesBody(),
    };
    const desc = this.description().trim();
    if (desc) body.description = desc;
    const call = this.editingId === null ? this.api.createGroup(body) : this.api.updateGroup(this.editingId, body);
    this.saving.set(true);
    this.message.set(null);
    call.subscribe({
      next: (saved) => {
        this.saving.set(false);
        this.ref.close(saved);
      },
      error: (err: unknown) => {
        this.saving.set(false);
        this.message.set(adminErrorMessage(err));
      },
    });
  }

  /** Só servidores Docker selecionados com algum oculto. Sempre enviado, senão o PUT apaga os ocultos. */
  private hiddenFilesBody(): Record<number, string[]> {
    const out: Record<number, string[]> = {};
    for (const id of this.serverIds()) {
      const files = this.hiddenFiles()[id];
      const server = this.allServers.find((s) => s.id === id);
      if (files && files.length > 0 && server?.type !== 'TOMCAT') out[id] = [...files];
    }
    return out;
  }

  /** Lista os containers dos servidores Docker selecionados que ainda não foram pedidos. */
  private loadDockerFiles(): void {
    for (const s of this.dockerSelected()) {
      if (s.id in this.fileErrors()) continue;
      this.fileErrors.update((m) => ({ ...m, [s.id]: false }));
      this.loadFiles(s.id);
    }
  }

  private loadFiles(serverId: number): void {
    this.api.listFiles(serverId).subscribe({
      next: (l) =>
        this.listed.update((m) => ({ ...m, [serverId]: l.map((f) => f.name).sort((a, b) => a.localeCompare(b)) })),
      error: () => this.fileErrors.update((m) => ({ ...m, [serverId]: true })),
    });
  }
}
