import { Injectable, inject } from '@angular/core';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { ApiService } from '../core/api.service';
import { TutorialDialogComponent } from './tutorial-dialog.component';

/** Abre o tutorial, no primeiro acesso (registra que foi visto) ou pelo menu (só mostra). */
@Injectable({ providedIn: 'root' })
export class TutorialService {
  private readonly api = inject(ApiService);
  private readonly dialog = inject(MatDialog);

  private ref?: MatDialogRef<TutorialDialogComponent>;

  /** Primeiro acesso: qualquer forma de o usuário fechar conta como visto. */
  showFirst(): void {
    const ref = this.open();
    ref.afterClosed().subscribe(() => {
      // this.ref só continua sendo este modal quando foi o usuário que o fechou
      if (this.ref !== ref) return;
      // Se falhar, o tutorial apenas volta no próximo login
      this.api.markTutorialSeen().subscribe({ error: () => undefined });
    });
  }

  /** Pelo menu: não altera o que aparece no próximo login. */
  show(): void {
    this.open();
  }

  /** Fecha sem registrar: usado ao sair do painel. */
  close(): void {
    const ref = this.ref;
    this.ref = undefined;
    ref?.close();
  }

  private open(): MatDialogRef<TutorialDialogComponent> {
    this.close();
    this.ref = this.dialog.open(TutorialDialogComponent, {
      width: '560px',
      maxWidth: '95vw',
      autoFocus: 'first-heading',
      // o Voltar do navegador não conta como visto; ao sair do painel, quem fecha é close()
      closeOnNavigation: false,
    });
    return this.ref;
  }
}
