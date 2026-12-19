import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthService } from './core/auth.service';
import { BrandMarkComponent } from './core/brand-mark';

@Component({
  selector: 'app-shell',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, BrandMarkComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="bar">
      <a class="brand" routerLink="/">
        <app-brand-mark />
        <span>Logs do Tomcat</span>
      </a>
      <nav aria-label="Principal">
        <a routerLink="/" routerLinkActive="active" [routerLinkActiveOptions]="{ exact: true }">Visualizador</a>
        @if (auth.isAdmin()) {
          <a routerLink="/admin/servidores" routerLinkActive="active">Servidores</a>
          <a routerLink="/admin/usuarios" routerLinkActive="active">Usuários</a>
          <a routerLink="/admin/perfis" routerLinkActive="active">Perfis</a>
          <a routerLink="/admin/grupos" routerLinkActive="active">Grupos</a>
          <a routerLink="/admin/auditoria" routerLinkActive="active">Auditoria</a>
        }
      </nav>
      <div class="who">
        <span class="avatar" aria-hidden="true">{{ initial() }}</span>
        <span class="name">{{ auth.user()?.username }}</span>
        <a class="out" routerLink="/trocar-senha" [queryParams]="{ voltar: router.url }">Trocar senha</a>
        <button type="button" class="out" (click)="sair()">Sair</button>
      </div>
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
    .who { margin-left: auto; display: flex; align-items: center; gap: 10px; }
    .avatar {
      display: grid;
      place-items: center;
      width: 28px;
      height: 28px;
      border-radius: 50%;
      background: var(--lt-petrol-2);
      border: 1px solid #2c5163;
      font-size: 0.8rem;
      font-weight: 650;
      text-transform: uppercase;
    }
    .name { font-size: 0.9rem; color: #c4d3db; }
    .out {
      font: inherit;
      font-size: 0.85rem;
      color: #e8f0f4;
      background: transparent;
      border: 1px solid #2c5163;
      border-radius: 6px;
      padding: 5px 12px;
      cursor: pointer;
      text-decoration: none;
    }
    .out:hover { background: var(--lt-petrol-2); }
    main { flex: 1; min-height: 0; overflow: auto; }
    @media (max-width: 720px) {
      .bar { gap: 12px; padding: 0 12px; overflow-x: auto; }
      .brand span, .name { display: none; }
    }
  `,
})
export class ShellComponent {
  protected readonly auth = inject(AuthService);
  protected readonly router = inject(Router);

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
