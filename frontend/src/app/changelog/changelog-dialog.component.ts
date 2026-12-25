import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, WritableSignal, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialogModule } from '@angular/material/dialog';
import { CHANGELOG_LABEL, ChangelogRelease } from '../core/models';
import { APP_VERSION } from '../core/version';

export interface ChangelogDialogData {
  /** Nulo = falha ao buscar. */
  releases: ChangelogRelease[] | null;
  /** Marca de "não exibir novamente", lida por quem abriu; nula = modal sem a caixa. */
  dismiss: WritableSignal<boolean> | null;
}

type ReleaseGroup = Pick<ChangelogRelease, 'version' | 'date' | 'items'> & { key: string };

/** Junta as publicações da mesma versão (sem versão, do mesmo dia), na ordem recebida: mais recente primeiro. */
function groupByVersion(releases: ChangelogRelease[]): ReleaseGroup[] {
  const groups = new Map<string, ReleaseGroup>();
  for (const { version, date, items } of releases) {
    const key = version ?? date;
    const group = groups.get(key);
    if (group) group.items = [...group.items, ...items];
    else groups.set(key, { key, version, date, items });
  }
  return [...groups.values()];
}

/** Modal com as novidades do painel, agrupadas por versão. */
@Component({
  selector: 'app-changelog-dialog',
  imports: [DatePipe, MatDialogModule, MatButtonModule, MatCheckboxModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>Novidades <small class="version">· Versão {{ version }}</small></h2>
    <mat-dialog-content>
      @if (data.releases === null) {
        <p class="empty" role="alert">Não foi possível carregar as novidades.</p>
      } @else {
        @for (group of groups; track group.key) {
          <section>
            <h3>@if (group.version) {Versão {{ group.version }} · }{{ group.date | date: 'dd/MM/yyyy' }}</h3>
            <ul>
              @for (item of group.items; track $index) {
                <li>
                  <span class="change-tag" [attr.data-type]="item.type">{{ label[item.type] }}</span>
                  <span>{{ item.text }}</span>
                </li>
              }
            </ul>
          </section>
        } @empty {
          <p class="empty">Nenhuma novidade publicada.</p>
        }
      }
    </mat-dialog-content>
    <mat-dialog-actions>
      @if (data.dismiss; as dismiss) {
        <mat-checkbox [checked]="dismiss()" (change)="dismiss.set($event.checked)">
          Não exibir novamente até haver novidades
        </mat-checkbox>
      }
      <button mat-button type="button" class="close" mat-dialog-close>Fechar</button>
    </mat-dialog-actions>
  `,
  styles: `
    .version { font-size: 0.85rem; font-weight: 400; color: var(--lt-ink-soft); }

    section + section { margin-top: 20px; }

    h3 {
      margin: 0 0 8px;
      font-size: 0.85rem;
      font-weight: 600;
      color: var(--lt-ink-soft);
    }

    ul {
      display: grid;
      gap: 8px;
      margin: 0;
      padding: 0;
      list-style: none;
    }

    li {
      display: grid;
      grid-template-columns: 72px 1fr;
      align-items: baseline;
      gap: 12px;
      color: var(--lt-ink);
    }

    .change-tag {
      justify-self: start;
      padding: 0 6px;
      font-size: 11px;
      line-height: 18px;
      font-weight: 600;
      white-space: nowrap;
      border-radius: 4px;
      color: #1d5a35;
      background: #d9f0e1;
    }

    .change-tag[data-type='MELHORIA'] { color: #1c4f7c; background: #dcebf8; }
    .change-tag[data-type='CORRECAO'] { color: #775000; background: #fcebc4; }

    .empty { margin: 0; color: var(--lt-ink-soft); }
    .close { margin-left: auto; }
  `,
})
export class ChangelogDialogComponent {
  protected readonly data = inject<ChangelogDialogData>(MAT_DIALOG_DATA);
  protected readonly label = CHANGELOG_LABEL;
  protected readonly version = APP_VERSION;
  protected readonly groups = groupByVersion(this.data.releases ?? []);
}
