import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Tela principal. Implementada na Tarefa 12. */
@Component({
  selector: 'app-viewer',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<p>Visualizador</p>`,
})
export class ViewerComponent {}
