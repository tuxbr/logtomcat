import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Implementada na Tarefa 14. */
@Component({
  selector: 'app-users',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<h2>Usuários</h2>`,
})
export class UsersComponent {}
