import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatToolbarModule } from '@angular/material/toolbar';
import { AuthService } from './core/auth.service';

@Component({
  selector: 'app-shell',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, MatToolbarModule, MatButtonModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-toolbar class="bar">
      <span class="brand">Logs do Tomcat</span>
      <nav>
        <a mat-button routerLink="/" routerLinkActive="active" [routerLinkActiveOptions]="{ exact: true }">Visualizador</a>
        @if (auth.isAdmin()) {
          <a mat-button routerLink="/admin/servidores" routerLinkActive="active">Servidores</a>
          <a mat-button routerLink="/admin/usuarios" routerLinkActive="active">Usuários</a>
          <a mat-button routerLink="/admin/auditoria" routerLinkActive="active">Auditoria</a>
        }
      </nav>
      <span class="spacer"></span>
      <span class="user">{{ auth.user()?.username }}</span>
      <button mat-stroked-button type="button" (click)="sair()">Sair</button>
    </mat-toolbar>
    <main><router-outlet /></main>
  `,
  styles: `
    :host { display: flex; flex-direction: column; height: 100%; }
    .bar { gap: 8px; }
    .brand { font-weight: 600; margin-right: 16px; }
    .spacer { flex: 1; }
    .user { font-size: 14px; margin-right: 8px; }
    .active { background: var(--mat-sys-secondary-container); }
    main { flex: 1; min-height: 0; padding: 12px 16px; box-sizing: border-box; }
  `,
})
export class ShellComponent {
  protected readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  protected sair(): void {
    this.auth.logout().subscribe({
      complete: () => void this.router.navigateByUrl('/login'),
      error: () => void this.router.navigateByUrl('/login'),
    });
  }
}
