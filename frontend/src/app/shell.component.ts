import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { MatMenuModule } from '@angular/material/menu';
import { AuthService } from './core/auth.service';
import { BrandMarkComponent } from './core/brand-mark';

@Component({
  selector: 'app-shell',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, MatMenuModule, BrandMarkComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="bar">
      @if (auth.isAdmin()) {
        <button type="button" class="burger" [matMenuTriggerFor]="navMenu" aria-label="Menu de navegação">
          <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><path d="M3 6h18M3 12h18M3 18h18" stroke="currentColor" stroke-width="2" stroke-linecap="round" /></svg>
        </button>
        <mat-menu #navMenu="matMenu">
          @for (l of links; track l.path) {
            <a mat-menu-item [routerLink]="l.path">{{ l.label }}</a>
          }
        </mat-menu>
      }
      <a class="brand" routerLink="/">
        <app-brand-mark />
        <span>Logs Monitor</span>
      </a>
      <nav aria-label="Principal">
        <a routerLink="/" routerLinkActive="active" [routerLinkActiveOptions]="{ exact: true }">Visualizador</a>
        @if (auth.isAdmin()) {
          @for (l of links.slice(1); track l.path) {
            <a [routerLink]="l.path" routerLinkActive="active">{{ l.label }}</a>
          }
        }
      </nav>
      <button type="button" class="who" [matMenuTriggerFor]="userMenu" aria-label="Menu do usuário">
        <span class="avatar" aria-hidden="true">{{ initial() }}</span>
        <span class="name">{{ auth.user()?.username }}</span>
        <svg class="caret" viewBox="0 0 24 24" width="16" height="16" aria-hidden="true"><path d="M7 10l5 5 5-5" fill="none" stroke="currentColor" stroke-width="2" /></svg>
      </button>
      <mat-menu #userMenu="matMenu" xPosition="before">
        <div class="menu-head">
          <strong>{{ auth.user()?.username }}</strong>
          <small>{{ auth.isAdmin() ? 'Administrador' : 'Leitor' }}</small>
        </div>
        <a mat-menu-item routerLink="/trocar-senha" [queryParams]="{ voltar: router.url }">Trocar senha</a>
        <button mat-menu-item type="button" (click)="sair()">Sair</button>
      </mat-menu>
    </header>
    <main><router-outlet /></main>
  `,
  styles: `
    :host { display: flex; flex-direction: column; height: 100%; }
    .bar {
      display: flex;
      align-items: center;
      gap: 28px;
      height: 52px;
      padding: 0 20px;
      background: var(--lt-petrol);
      color: #e8f0f4;
      flex: none;
    }
    .brand {
      display: flex;
      align-items: center;
      gap: 10px;
      color: inherit;
      text-decoration: none;
      font-weight: 640;
      font-size: 1.02rem;
      letter-spacing: -0.005em;
    }
    nav { display: flex; gap: 4px; height: 100%; }
    nav a {
      display: flex;
      align-items: center;
      padding: 0 12px;
      color: #9fb4c0;
      text-decoration: none;
      font-weight: 520;
      border-bottom: 2px solid transparent;
      transition: color 120ms;
    }
    nav a:hover { color: #e8f0f4; }
    nav a.active { color: #ffffff; border-bottom-color: #3cc4cf; }
    .who {
      margin-left: auto;
      display: flex;
      align-items: center;
      gap: 8px;
      font: inherit;
      color: #c4d3db;
      background: transparent;
      border: 0;
      border-radius: 6px;
      padding: 4px 8px;
      cursor: pointer;
    }
    .who:hover, .burger:hover { background: var(--lt-petrol-2); }
    .avatar {
      display: grid;
      place-items: center;
      width: 28px;
      height: 28px;
      border-radius: 50%;
      background: var(--lt-petrol-2);
      border: 1px solid #2c5163;
      color: #e8f0f4;
      font-size: 0.8rem;
      font-weight: 650;
      text-transform: uppercase;
    }
    .name { font-size: 0.9rem; }
    .caret { color: #9fb4c0; }
    .burger {
      display: none;
      place-items: center;
      width: 36px;
      height: 36px;
      color: #e8f0f4;
      background: transparent;
      border: 0;
      border-radius: 6px;
      cursor: pointer;
    }
    .menu-head {
      display: flex;
      flex-direction: column;
      padding: 8px 16px 10px;
      margin-bottom: 4px;
      border-bottom: 1px solid var(--lt-line);
      small { color: var(--lt-ink-soft); }
    }
    main { flex: 1; min-height: 0; overflow: auto; }
    @media (max-width: 900px) {
      .bar { gap: 8px; padding: 0 10px; }
      nav { display: none; }
      .burger { display: grid; }
      .name, .caret { display: none; }
    }
  `,
})
export class ShellComponent {
  protected readonly auth = inject(AuthService);
  protected readonly router = inject(Router);
  protected readonly links = [
    { path: '/', label: 'Visualizador' },
    { path: '/admin/servidores', label: 'Servidores' },
    { path: '/admin/usuarios', label: 'Usuários' },
    { path: '/admin/perfis', label: 'Perfis' },
    { path: '/admin/grupos', label: 'Grupos' },
    { path: '/admin/auditoria', label: 'Auditoria' },
  ];

  protected initial(): string {
    return (this.auth.user()?.username ?? '?').charAt(0);
  }

  protected sair(): void {
    this.auth.logout().subscribe({
      complete: () => void this.router.navigateByUrl('/login'),
      error: () => void this.router.navigateByUrl('/login'),
    });
  }
}
