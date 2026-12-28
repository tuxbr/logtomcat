import { ChangeDetectionStrategy, Component } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialogModule } from '@angular/material/dialog';

/** Teclas de atalho do visualizador, tratadas em ViewerComponent.onKeydown e onEscape. */
const SHORTCUTS: { keys: string[]; action: string }[] = [
  { keys: ['Alt+S'], action: 'Abrir a lista de Servidores' },
  { keys: ['Alt+A', 'Alt+C'], action: 'Abrir a lista de Arquivos ou Containers' },
  { keys: ['Alt+T'], action: 'Abrir nova aba de log' },
  { keys: ['Alt+D'], action: 'Alternar visualização lado a lado (Split View)' },
  { keys: ['F3'], action: 'Ir para a próxima ocorrência do texto ou nível selecionado' },
  { keys: ['Shift+F3'], action: 'Ir para a ocorrência anterior do texto ou nível selecionado' },
  { keys: ['Alt+M'], action: 'Maximizar ou restaurar a área do log' },
  { keys: ['Esc'], action: 'Restaurar a área do log' },
  { keys: ['F1'], action: 'Mostrar esta ajuda' },
];

/** Modal com as teclas de atalho disponíveis. */
@Component({
  selector: 'app-shortcuts-dialog',
  imports: [MatDialogModule, MatButtonModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>Teclas de atalho</h2>
    <mat-dialog-content>
      <dl>
        @for (s of shortcuts; track s.action) {
          <dt>
            @for (k of s.keys; track k) {
              @if (!$first) { <span class="or">ou</span> }
              <kbd>{{ k }}</kbd>
            }
          </dt>
          <dd>{{ s.action }}</dd>
        }
      </dl>
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>Fechar</button>
    </mat-dialog-actions>
  `,
  styles: `
    dl {
      display: grid;
      grid-template-columns: auto 1fr;
      align-items: center;
      gap: 12px 20px;
      margin: 0;
    }

    dt { white-space: nowrap; }
    dd { margin: 0; color: var(--lt-ink); }

    .or {
      margin: 0 4px;
      font-size: 0.8rem;
      color: var(--lt-ink-soft);
    }

    kbd {
      display: inline-block;
      padding: 2px 8px;
      font: 600 0.8rem var(--lt-mono);
      color: var(--lt-ink);
      background: var(--lt-field);
      border: 1px solid var(--lt-line);
      border-bottom-width: 2px;
      border-radius: 4px;
    }
  `,
})
export class ShortcutsDialogComponent {
  protected readonly shortcuts = SHORTCUTS;
}
