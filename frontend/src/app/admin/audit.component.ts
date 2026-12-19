import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatPaginatorIntl, MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatSelectModule } from '@angular/material/select';
import { MatTableModule } from '@angular/material/table';
import { ApiService } from '../core/api.service';
import { AuditEvent, ServerSummary } from '../core/models';
import { ptBrPaginatorIntl } from '../core/paginator-intl';

const ACTION_LABEL: Record<AuditEvent['action'], string> = {
  LIST: 'Listagem',
  TAIL: 'Últimas linhas',
  SEARCH: 'Filtro',
  STREAM: 'Ao vivo',
  DOWNLOAD: 'Download',
};

@Component({
  selector: 'app-audit',
  providers: [{ provide: MatPaginatorIntl, useFactory: ptBrPaginatorIntl }],
  imports: [DatePipe, MatTableModule, MatPaginatorModule, MatFormFieldModule, MatInputModule, MatSelectModule, MatButtonModule],
  host: { class: 'page' },
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="page-head">
      <div>
        <h1 class="page-title">Auditoria</h1>
        <p class="page-lede">Quem abriu qual arquivo, de qual servidor e de que forma.</p>
      </div>
    </header>

    <section class="filters">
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

    <div class="surface">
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
  `,
  styles: `
    .filters { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 12px; }
    .server { width: 220px; }
    .msg { padding: 6px 10px; border-radius: 4px; background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); }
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
