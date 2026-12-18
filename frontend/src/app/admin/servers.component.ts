import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Implementada na Tarefa 14. */
@Component({
  selector: 'app-servers',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<h2>Servidores</h2>`,
})
export class ServersComponent {}
