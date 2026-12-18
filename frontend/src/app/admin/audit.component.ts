import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Implementada na Tarefa 14. */
@Component({
  selector: 'app-audit',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<h2>Auditoria</h2>`,
})
export class AuditComponent {}
