import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { ApiService } from '../core/api.service';
import {
  AccessGroup,
  CATEGORIES,
  CATEGORY_LABEL,
  ServerCategory,
  ServerInput,
  ServerSummary,
  ServerType,
} from '../core/models';
import { adminErrorMessage } from './admin-errors';

export interface ServerDialogData {
  server: ServerSummary | null;
  groups: AccessGroup[];
}

/** Modal de criação e edição de servidor: começa pelo Tipo (que define os campos seguintes) e termina em Controle de acesso. */
@Component({
  selector: 'app-server-dialog',
  imports: [MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ isEdit ? 'Editar servidor' : 'Novo servidor' }}</h2>
    <form (submit)="save(); $event.preventDefault()">
      <mat-dialog-content class="body">
        <div class="grid">
          <mat-form-field appearance="outline" subscriptSizing="dynamic" [class.full]="type() === 'DOCKER'">
            <mat-label>Tipo</mat-label>
            <mat-select [value]="type()" (selectionChange)="setType($event.value)">
              <mat-option value="TOMCAT">Tomcat</mat-option>
              <mat-option value="DOCKER">Docker</mat-option>
            </mat-select>
          </mat-form-field>

          @if (type() === 'TOMCAT') {
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>Versão do Tomcat</mat-label>
              <input matInput [value]="tomcatVersion()" (input)="tomcatVersion.set(val($event))" />
            </mat-form-field>
          }

          <mat-form-field appearance="outline" subscriptSizing="dynamic">
            <mat-label>Nome</mat-label>
            <input matInput required [value]="name()" (input)="name.set(val($event))" />
          </mat-form-field>

          <mat-form-field appearance="outline" subscriptSizing="dynamic">
            <mat-label>Categoria</mat-label>
            <mat-select [value]="category()" (selectionChange)="category.set($event.value)">
              <mat-option [value]="null">Sem categoria</mat-option>
              @for (c of categories; track c) {
                <mat-option [value]="c">{{ categoryLabel[c] }}</mat-option>
              }
            </mat-select>
          </mat-form-field>

          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="full">
            <mat-label>URL do agente</mat-label>
            <input
              matInput
              required
              [placeholder]="type() === 'DOCKER' ? 'http://logagent-docker:8080' : 'http://servidor:8080/logagent'"
              [value]="baseUrl()"
              (input)="baseUrl.set(val($event))"
            />
          </mat-form-field>

          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="full">
            <mat-label>Token do agente</mat-label>
            <input matInput type="password" autocomplete="new-password" [value]="token()" (input)="token.set(val($event))" />
            @if (isEdit) {
              <mat-hint>Deixe vazio para manter o token atual</mat-hint>
            }
          </mat-form-field>
        </div>

        <section class="access" aria-labelledby="access-title">
          <h3 id="access-title" class="section-title">Controle de acesso</h3>
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="full">
            <mat-label>Grupos</mat-label>
            <mat-select multiple [value]="groupIds()" (selectionChange)="groupIds.set($event.value)">
              @for (g of data.groups; track g.id) {
                <mat-option [value]="g.id">{{ g.name }}{{ g.active ? '' : ' (inativo)' }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
        </section>

        @if (formTestResult(); as r) {
          <p class="form-test" [class.ok]="r.ok === true" [class.err]="r.ok === false" role="status">{{ r.text }}</p>
        }

        @if (message(); as msg) {
          <p class="msg" role="alert">{{ msg }}</p>
        }
      </mat-dialog-content>

      <mat-dialog-actions class="dialog-actions">
        <button mat-button type="button" (click)="testForm()" [disabled]="!canTestForm()">Testar conexão</button>
        <span class="spacer"></span>
        <button mat-button type="button" (click)="cancel()">Cancelar</button>
        <button mat-flat-button type="submit" [disabled]="!canSave()">Salvar</button>
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    .body { padding-top: 8px; }
    .grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px 12px; }
    .full { grid-column: 1 / -1; width: 100%; }
    .access {
      margin-top: 18px;
      padding-top: 16px;
      border-top: 1px solid var(--lt-line);
      display: flex;
      flex-direction: column;
      gap: 10px;
    }
    .section-title {
      margin: 0;
      font-size: 0.78rem;
      font-weight: 600;
      letter-spacing: 0.04em;
      text-transform: uppercase;
      color: var(--lt-ink-soft);
    }
    .form-test {
      margin: 14px 0 0;
      padding: 6px 10px;
      border-radius: 6px;
      font-size: 0.88rem;
      background: var(--mat-sys-surface-container);
      color: var(--lt-ink);
    }
    .form-test.ok { background: var(--mat-sys-secondary-container); color: var(--mat-sys-on-secondary-container); }
    .form-test.err { background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); }
    .msg {
      margin: 14px 0 0;
      padding: 6px 10px;
      border-radius: 6px;
      background: var(--mat-sys-error-container);
      color: var(--mat-sys-on-error-container);
    }
    .dialog-actions { display: flex; align-items: center; gap: 8px; }
    .spacer { flex: 1; }
    @media (max-width: 560px) {
      .grid { grid-template-columns: 1fr; }
    }
  `,
})
export class ServerDialogComponent {
  private readonly api = inject(ApiService);
  protected readonly data = inject<ServerDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<ServerDialogComponent, boolean>>(MatDialogRef);

  protected readonly editingId = this.data.server?.id ?? null;
  protected readonly isEdit = this.editingId !== null;
  protected readonly categories = CATEGORIES;
  protected readonly categoryLabel = CATEGORY_LABEL;

  protected readonly type = signal<ServerType>(this.data.server?.type ?? 'TOMCAT');
  protected readonly name = signal(this.data.server?.name ?? '');
  protected readonly baseUrl = signal(this.data.server?.baseUrl ?? '');
  protected readonly tomcatVersion = signal(this.data.server?.tomcatVersion ?? '');
  protected readonly category = signal<ServerCategory | null>(this.data.server?.category ?? null);
  protected readonly token = signal('');
  protected readonly groupIds = signal<number[]>((this.data.server?.groups ?? []).map((g) => g.id));

  protected readonly saving = signal(false);
  protected readonly message = signal<string | null>(null);
  protected readonly formTesting = signal(false);
  protected readonly formTestResult = signal<{ text: string; ok: boolean | null } | null>(null);

  protected readonly canSave = computed(
    () =>
      !this.saving() &&
      this.name().trim() !== '' &&
      this.baseUrl().trim() !== '' &&
      (this.isEdit || this.token().trim() !== ''),
  );

  /** Ao editar, token vazio usa o token guardado. */
  protected readonly canTestForm = computed(
    () => !this.formTesting() && this.baseUrl().trim() !== '' && (this.isEdit || this.token().trim() !== ''),
  );

  protected val(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected setType(t: ServerType): void {
    this.type.set(t);
    if (t === 'DOCKER') this.tomcatVersion.set('');
  }

  protected cancel(): void {
    this.ref.close(false);
  }

  protected save(): void {
    if (!this.canSave()) return;
    const body: ServerInput = {
      name: this.name().trim(),
      baseUrl: this.baseUrl().trim(),
      type: this.type(),
      tomcatVersion: this.type() === 'DOCKER' ? '' : this.tomcatVersion().trim(),
      token: this.token().trim(),
      category: this.category(),
      groupIds: this.groupIds(),
    };
    const call = this.editingId === null ? this.api.createServer(body) : this.api.updateServer(this.editingId, body);
    this.saving.set(true);
    this.message.set(null);
    call.subscribe({
      next: () => {
        this.saving.set(false);
        this.ref.close(true);
      },
      error: (err: unknown) => {
        this.saving.set(false);
        this.message.set(adminErrorMessage(err));
      },
    });
  }

  protected testForm(): void {
    if (!this.canTestForm()) return;
    this.formTesting.set(true);
    this.formTestResult.set({ text: 'Testando…', ok: null });
    this.api
      .testServerDraft({ id: this.editingId, baseUrl: this.baseUrl().trim(), token: this.token().trim() })
      .subscribe({
        next: (r) => {
          this.formTesting.set(false);
          this.formTestResult.set(
            r.ok
              ? { text: `OK: ${r.info?.serverInfo ?? 'agente respondeu'}`, ok: true }
              : { text: `Falhou: ${r.error ?? 'erro'}`, ok: false },
          );
        },
        error: (err: unknown) => {
          this.formTesting.set(false);
          this.formTestResult.set({ text: `Falhou: ${adminErrorMessage(err)}`, ok: false });
        },
      });
  }
}
