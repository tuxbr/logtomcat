import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatPaginatorIntl, MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatSelectModule } from '@angular/material/select';
import { MatTabsModule } from '@angular/material/tabs';
import { MatTableModule } from '@angular/material/table';
import { ApiService } from '../core/api.service';
import { ACTION_LABEL as SERVER_ACTION_LABEL, AdminAuditEvent, AuditEvent, ServerAction, ServerSummary } from '../core/models';
import { ptBrPaginatorIntl } from '../core/paginator-intl';

const ACTION_LABEL: Record<AuditEvent['action'], string> = {
  LIST: 'Listagem',
  TAIL: 'Últimas linhas',
  SEARCH: 'Filtro',
  STREAM: 'Ao vivo',
  DOWNLOAD: 'Download',
};

const ADMIN_ACTION_LABEL: Record<string, string> = {
  GROUP_CREATED: 'Grupo criado',
  GROUP_DELETED: 'Grupo excluído',
  GROUP_RENAMED: 'Grupo renomeado',
  GROUP_ACTIVATED: 'Grupo ativado',
  GROUP_DEACTIVATED: 'Grupo desativado',
  GROUP_ACTION_ADDED: 'Ação concedida',
  GROUP_ACTION_REMOVED: 'Ação retirada',
  GROUP_SERVER_ADDED: 'Servidor incluído',
  GROUP_SERVER_REMOVED: 'Servidor retirado',
  SERVER_ACTIVATED: 'Servidor ativado',
  SERVER_DEACTIVATED: 'Servidor desativado',
  GROUP_USER_ADDED: 'Usuário incluído',
  GROUP_USER_REMOVED: 'Usuário retirado',
  PROFILE_CREATED: 'Perfil criado',
  PROFILE_DELETED: 'Perfil excluído',
  PROFILE_RENAMED: 'Perfil renomeado',
  PROFILE_ACTIVATED: 'Perfil ativado',
  PROFILE_DEACTIVATED: 'Perfil desativado',
  USER_PROFILE_ADDED: 'Perfil concedido',
  USER_PROFILE_REMOVED: 'Perfil retirado',
  USER_RENAMED: 'Nome alterado',
  USER_DELETED: 'Usuário excluído',
  GROUP_PROFILE_ADDED: 'Perfil incluído',
  GROUP_PROFILE_REMOVED: 'Perfil retirado do grupo',
};

@Component({
  selector: 'app-audit',
  providers: [{ provide: MatPaginatorIntl, useFactory: ptBrPaginatorIntl }],
  imports: [DatePipe, MatTableModule, MatPaginatorModule, MatFormFieldModule, MatInputModule, MatSelectModule, MatButtonModule, MatTabsModule],
  host: { class: 'page' },
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="page-head">
      <div>
        <h1 class="page-title">Auditoria</h1>
        <p class="page-lede">Quem abriu qual arquivo, de qual servidor e de que forma.</p>
      </div>
    </header>

    <mat-tab-group mat-stretch-tabs="false" animationDuration="0ms" (selectedIndexChange)="onTab($event)">
      <mat-tab label="Visualizações">
        <ng-template matTabContent>
    <div class="surface">
    <section class="filters lt-compact" aria-label="Filtros">
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Usuário</mat-label>
        <input matInput [value]="username()" (input)="username.set(val($event))" (keyup.enter)="applyFilter()" />
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic" class="server">
        <mat-label>Servidor</mat-label>
        <mat-select [value]="serverId()" (selectionChange)="serverId.set($event.value)">
          <mat-option [value]="null">Todos</mat-option>
          @for (s of servers(); track s.id) {
            <mat-option [value]="s.id">{{ s.name }}</mat-option>
          }
        </mat-select>
      </mat-form-field>
      <button mat-flat-button type="button" (click)="applyFilter()">Filtrar</button>
      <button mat-button type="button" (click)="clearFilter()">Limpar</button>
    </section>

    @if (error(); as msg) {
      <p class="msg" role="alert">{{ msg }}</p>
    }

    <table mat-table [dataSource]="events()">
      <ng-container matColumnDef="at">
        <th mat-header-cell *matHeaderCellDef>Quando</th>
        <td mat-cell *matCellDef="let e">{{ e.at | date: 'dd/MM/yyyy HH:mm:ss' }}</td>
      </ng-container>
      <ng-container matColumnDef="username">
        <th mat-header-cell *matHeaderCellDef>Usuário</th>
        <td mat-cell *matCellDef="let e">{{ e.username }}</td>
      </ng-container>
      <ng-container matColumnDef="serverName">
        <th mat-header-cell *matHeaderCellDef>Servidor</th>
        <td mat-cell *matCellDef="let e">{{ e.serverName }}</td>
      </ng-container>
      <ng-container matColumnDef="file">
        <th mat-header-cell *matHeaderCellDef>Arquivo</th>
        <td mat-cell *matCellDef="let e">{{ e.file ?? '—' }}</td>
      </ng-container>
      <ng-container matColumnDef="action">
        <th mat-header-cell *matHeaderCellDef>Ação</th>
        <td mat-cell *matCellDef="let e">{{ label(e.action) }}</td>
      </ng-container>
      <tr mat-header-row *matHeaderRowDef="columns"></tr>
      <tr mat-row *matRowDef="let row; columns: columns"></tr>
    </table>

    <mat-paginator [length]="total()" [pageIndex]="page()" [pageSize]="size()" [pageSizeOptions]="[25, 50, 100, 200]"
                   (page)="onPage($event)" aria-label="Páginas da auditoria" />
    </div>
        </ng-template>
      </mat-tab>
      <mat-tab label="Administração">
        <ng-template matTabContent>
    <div class="surface">
    <section class="filters lt-compact" aria-label="Filtros">
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Quem fez</mat-label>
        <input matInput [value]="actor()" (input)="actor.set(val($event))" (keyup.enter)="applyAdminFilter()" />
      </mat-form-field>
      <button mat-flat-button type="button" (click)="applyAdminFilter()">Filtrar</button>
      <button mat-button type="button" (click)="clearAdminFilter()">Limpar</button>
    </section>

    @if (adminError(); as msg) {
      <p class="msg" role="alert">{{ msg }}</p>
    }

    <table mat-table [dataSource]="adminEvents()">
      <ng-container matColumnDef="at">
        <th mat-header-cell *matHeaderCellDef>Quando</th>
        <td mat-cell *matCellDef="let e">{{ e.at | date: 'dd/MM/yyyy HH:mm:ss' }}</td>
      </ng-container>
      <ng-container matColumnDef="actor">
        <th mat-header-cell *matHeaderCellDef>Quem fez</th>
        <td mat-cell *matCellDef="let e">{{ e.actor }}</td>
      </ng-container>
      <ng-container matColumnDef="action">
        <th mat-header-cell *matHeaderCellDef>Ação</th>
        <td mat-cell *matCellDef="let e">{{ adminLabel(e.action) }}</td>
      </ng-container>
      <ng-container matColumnDef="targetName">
        <th mat-header-cell *matHeaderCellDef>Alvo</th>
        <td mat-cell *matCellDef="let e">{{ e.targetName }}</td>
      </ng-container>
      <ng-container matColumnDef="details">
        <th mat-header-cell *matHeaderCellDef>Detalhe</th>
        <td mat-cell *matCellDef="let e">{{ adminDetail(e) }}</td>
      </ng-container>
      <tr mat-header-row *matHeaderRowDef="adminColumns"></tr>
      <tr mat-row *matRowDef="let row; columns: adminColumns"></tr>
    </table>

    <mat-paginator [length]="adminTotal()" [pageIndex]="adminPage()" [pageSize]="adminSize()" [pageSizeOptions]="[25, 50, 100, 200]"
                   (page)="onAdminPage($event)" aria-label="Páginas da auditoria administrativa" />
    </div>
        </ng-template>
      </mat-tab>
    </mat-tab-group>
  `,
  styles: `
    /* O corpo da aba corta o que passa da borda: o respiro acima preserva rótulos e contornos. */
    .surface { margin-top: 20px; }
    .filters { --ctl-h: 40px; display: flex; flex-wrap: wrap; align-items: center; gap: 12px; padding: 16px; border-bottom: 1px solid var(--lt-line); }
    .server { width: 220px; }
    .msg { margin: 12px 16px; padding: 6px 10px; border-radius: 4px; background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); }
  `,
})
export class AuditComponent {
  private readonly api = inject(ApiService);

  protected readonly columns = ['at', 'username', 'serverName', 'file', 'action'];
  protected readonly servers = signal<ServerSummary[]>([]);
  protected readonly events = signal<AuditEvent[]>([]);
  protected readonly total = signal(0);
  protected readonly page = signal(0);
  protected readonly size = signal(50);
  protected readonly username = signal('');
  protected readonly serverId = signal<number | null>(null);
  protected readonly error = signal<string | null>(null);

  protected readonly adminColumns = ['at', 'actor', 'action', 'targetName', 'details'];
  protected readonly adminEvents = signal<AdminAuditEvent[]>([]);
  protected readonly adminTotal = signal(0);
  protected readonly adminPage = signal(0);
  protected readonly adminSize = signal(50);
  protected readonly actor = signal('');
  protected readonly adminError = signal<string | null>(null);
  private adminLoaded = false;

  constructor() {
    this.api.listServers().subscribe({ next: (list) => this.servers.set(list), error: () => undefined });
    this.load();
  }

  protected val(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected label(action: AuditEvent['action']): string {
    return ACTION_LABEL[action] ?? action;
  }

  protected adminLabel(action: string): string {
    return ADMIN_ACTION_LABEL[action] ?? action;
  }

  protected adminDetail(e: AdminAuditEvent): string {
    if (!e.details) return '—';
    const grant = e.action === 'GROUP_ACTION_ADDED' || e.action === 'GROUP_ACTION_REMOVED';
    return grant && Object.hasOwn(SERVER_ACTION_LABEL, e.details) ? SERVER_ACTION_LABEL[e.details as ServerAction] : e.details;
  }

  protected onTab(index: number): void {
    if (index === 1 && !this.adminLoaded) {
      this.adminLoaded = true;
      this.loadAdmin();
    }
  }

  protected applyAdminFilter(): void {
    this.adminPage.set(0);
    this.loadAdmin();
  }

  protected clearAdminFilter(): void {
    this.actor.set('');
    this.applyAdminFilter();
  }

  protected onAdminPage(e: PageEvent): void {
    this.adminPage.set(e.pageIndex);
    this.adminSize.set(e.pageSize);
    this.loadAdmin();
  }

  private loadAdmin(): void {
    this.adminError.set(null);
    this.api
      .adminAudit({ actor: this.actor().trim() || undefined, page: this.adminPage(), size: this.adminSize() })
      .subscribe({
        next: (p) => {
          this.adminEvents.set(p.content);
          this.adminTotal.set(p.totalElements);
          this.adminPage.set(p.page);
        },
        error: () => this.adminError.set('Não foi possível carregar a auditoria administrativa.'),
      });
  }

  protected applyFilter(): void {
    this.page.set(0);
    this.load();
  }

  protected clearFilter(): void {
    this.username.set('');
    this.serverId.set(null);
    this.applyFilter();
  }

  protected onPage(e: PageEvent): void {
    this.page.set(e.pageIndex);
    this.size.set(e.pageSize);
    this.load();
  }

  private load(): void {
    this.error.set(null);
    this.api
      .audit({
        username: this.username().trim() || undefined,
        serverId: this.serverId() ?? undefined,
        page: this.page(),
        size: this.size(),
      })
      .subscribe({
        next: (p) => {
          this.events.set(p.content);
          this.total.set(p.totalElements);
          this.page.set(p.page);
        },
        error: () => this.error.set('Não foi possível carregar a auditoria.'),
      });
  }
}
