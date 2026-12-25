import { Injectable, inject, signal } from '@angular/core';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { Subscription } from 'rxjs';
import { ApiService } from '../core/api.service';
import { ChangelogRelease } from '../core/models';
import { ChangelogDialogComponent, ChangelogDialogData } from './changelog-dialog.component';

/** Abre as novidades, após o login (pendentes) ou pelo menu (todas), e registra a dispensa. */
@Injectable({ providedIn: 'root' })
export class ChangelogService {
  private readonly api = inject(ApiService);
  private readonly dialog = inject(MatDialog);

  private request?: Subscription;
  private ref?: MatDialogRef<ChangelogDialogComponent>;

  /** Só as pendentes, com a opção de não exibir de novo. Sem pendentes ou com erro, não abre nada. */
  showPending(): void {
    this.close();
    this.request = this.api.changelog().subscribe({
      next: (all) => {
        const releases = all.filter((r) => r.pending);
        if (releases.length > 0) this.openPending(releases);
      },
      error: () => undefined,
    });
  }

  /** Todas as publicações, sem alterar o que aparece no próximo login. */
  showAll(): void {
    this.close();
    this.request = this.api.changelog().subscribe({
      next: (releases) => this.open({ releases, dismiss: null }),
      error: () => this.open({ releases: null, dismiss: null }),
    });
  }

  /** Cancela a busca em andamento e fecha o modal sem dispensar: usado ao sair do painel. */
  close(): void {
    this.request?.unsubscribe();
    const ref = this.ref;
    this.ref = undefined;
    ref?.close();
  }

  private openPending(releases: ChangelogRelease[]): void {
    const dismiss = signal(false);
    const ref = this.open({ releases, dismiss });
    ref.afterClosed().subscribe(() => {
      // this.ref só continua sendo este modal quando foi o usuário que o fechou
      if (this.ref !== ref || !dismiss()) return;
      // Se falhar, as novidades apenas voltam no próximo login
      this.api.dismissChangelog(Math.max(...releases.map((r) => r.id))).subscribe({ error: () => undefined });
    });
  }

  private open(data: ChangelogDialogData): MatDialogRef<ChangelogDialogComponent> {
    this.ref = this.dialog.open(ChangelogDialogComponent, {
      data,
      width: '560px',
      maxWidth: '95vw',
      autoFocus: 'dialog',
    });
    return this.ref;
  }
}
