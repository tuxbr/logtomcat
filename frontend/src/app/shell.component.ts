import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { MatMenuModule } from '@angular/material/menu';
import { ChangelogService } from './changelog/changelog.service';
import { AuthService } from './core/auth.service';
import { BrandMarkComponent } from './core/brand-mark';
import { ThemeService } from './core/theme.service';
import { APP_VERSION } from './core/version';
import { TutorialService } from './tutorial/tutorial.service';

type NavIcon = 'viewer' | 'servers' | 'users' | 'profiles' | 'groups' | 'audit';

interface NavItem {
  path: string;
  label: string;
  icon: NavIcon;
  exact?: boolean;
  adminOnly?: boolean;
}

interface NavGroup {
  label: string;
  items: NavItem[];
}

const SIDEBAR_KEY = 'lt.sidebarCollapsed';
const MOBILE_QUERY = '(max-width: 900px)';

const NAV_GROUPS: NavGroup[] = [
  {
    label: 'Monitoramento',
    items: [{ path: '/', label: 'Visualizador', icon: 'viewer', exact: true }],
  },
  {
    label: 'Infraestrutura',
    items: [{ path: '/admin/servidores', label: 'Servidores', icon: 'servers', adminOnly: true }],
  },
  {
    label: 'Controle de acesso',
    items: [
      { path: '/admin/usuarios', label: 'Usuários', icon: 'users', adminOnly: true },
      { path: '/admin/perfis', label: 'Perfis', icon: 'profiles', adminOnly: true },
      { path: '/admin/grupos', label: 'Grupos', icon: 'groups', adminOnly: true },
    ],
  },
  {
    label: 'Governança',
    items: [{ path: '/admin/auditoria', label: 'Auditoria', icon: 'audit', adminOnly: true }],
  },
];

@Component({
  selector: 'app-shell',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, MatMenuModule, BrandMarkComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(document:keydown.escape)': 'closeMobileSidebar()',
    '[class.sidebar-collapsed]': 'sidebarCollapsed()',
    '[class.sidebar-mobile-open]': 'mobileOpen()',
  },
  template: `
    <header class="bar">
      <button
        type="button"
        class="sidebar-toggle"
        (click)="toggleSidebar()"
        [attr.aria-expanded]="sidebarExpanded()"
        [attr.aria-label]="sidebarExpanded() ? 'Esconder menu lateral' : 'Mostrar menu lateral'"
        [title]="sidebarExpanded() ? 'Esconder menu lateral' : 'Mostrar menu lateral'"
      >
        <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
          <rect x="3" y="4" width="18" height="16" rx="2" fill="none" stroke="currentColor" stroke-width="1.8" />
          <path d="M9 4v16" stroke="currentColor" stroke-width="1.8" />
        </svg>
      </button>

      <a class="brand" routerLink="/" (click)="closeMobileSidebar()">
        <app-brand-mark />
        <span>Logs Monitor</span>
      </a>

      <button
        type="button"
        class="theme-toggle"
        (click)="theme.toggle()"
        [attr.aria-label]="theme.dark() ? 'Ativar modo claro' : 'Ativar modo escuro'"
        [title]="theme.dark() ? 'Ativar modo claro' : 'Ativar modo escuro'"
      >
        <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          @if (theme.dark()) {
            <circle cx="12" cy="12" r="4" />
            <path d="M12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M18.7 5.3l-1.4 1.4M6.7 17.3l-1.4 1.4" />
          } @else {
            <path d="M20 14.5A8.5 8.5 0 0 1 9.5 4a8.5 8.5 0 1 0 10.5 10.5z" />
          }
        </svg>
      </button>

      <button type="button" class="who" [matMenuTriggerFor]="userMenu" aria-label="Menu do usuário">
        <span class="avatar" aria-hidden="true">{{ initial() }}</span>
        <span class="name">{{ auth.user()?.username }}</span>
        <svg class="caret" viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
          <path d="M7 10l5 5 5-5" fill="none" stroke="currentColor" stroke-width="2" />
        </svg>
      </button>
      <mat-menu #userMenu="matMenu" xPosition="before">
        <div class="menu-head">
          <svg class="menu-icon" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
            <circle cx="12" cy="8" r="4" fill="none" stroke="currentColor" stroke-width="1.8" />
            <path d="M4.5 20a7.5 7.5 0 0 1 15 0" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
          </svg>
          <div class="menu-user">
            <strong>{{ auth.user()?.username }}</strong>
            <small>{{ auth.isAdmin() ? 'Administrador' : 'Leitor' }}</small>
          </div>
        </div>
        <button mat-menu-item type="button" (click)="openTutorial()">
          <svg matMenuItemIcon class="menu-icon" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
            <circle cx="12" cy="12" r="9" fill="none" stroke="currentColor" stroke-width="1.8" />
            <path d="M9.5 9.5a2.5 2.5 0 1 1 3.6 2.2c-.8.4-1.1.9-1.1 1.8M12 16.8v.2" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
          Tutorial
        </button>
        <button mat-menu-item type="button" (click)="changelog.showAll()">
          <svg matMenuItemIcon class="menu-icon" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
            <path d="M11 4l1.9 5.1L18 11l-5.1 1.9L11 18l-1.9-5.1L4 11l5.1-1.9L11 4zM19 3v4M17 5h4M19 17v4M17 19h4" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
          Novidades
        </button>
        <a mat-menu-item routerLink="/trocar-senha" [queryParams]="{ voltar: router.url }">
          <svg matMenuItemIcon class="menu-icon" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
            <rect x="5" y="11" width="14" height="10" rx="2" fill="none" stroke="currentColor" stroke-width="1.8" />
            <path d="M8 11V7a4 4 0 0 1 8 0v4M12 15v2" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
          Trocar senha
        </a>
        <button mat-menu-item type="button" (click)="sair()">
          <svg matMenuItemIcon class="menu-icon" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
            <path d="M10 4H6a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h4M15 8l4 4-4 4M19 12H9" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
          Sair
        </button>
      </mat-menu>
    </header>

    <div class="workspace">
      @if (mobileOpen()) {
        <div class="scrim" (click)="closeMobileSidebar()" aria-hidden="true"></div>
      }

      <aside class="sidebar" aria-label="Menu lateral">
        <nav class="nav" aria-label="Principal">
          @for (group of visibleGroups(); track group.label) {
            <section class="nav-group" [attr.aria-label]="group.label">
              <h2 class="nav-group-title">{{ group.label }}</h2>
              <ul class="nav-list">
                @for (item of group.items; track item.path) {
                  <li>
                    <a
                      class="nav-item"
                      [routerLink]="item.path"
                      routerLinkActive="active"
                      [routerLinkActiveOptions]="{ exact: !!item.exact }"
                      (click)="closeMobileSidebar()"
                    >
                      <svg class="nav-icon" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
                        @switch (item.icon) {
                          @case ('viewer') {
                            <rect x="3" y="4" width="18" height="16" rx="2" fill="none" stroke="currentColor" stroke-width="1.8" />
                            <path d="M7 9l3 3-3 3M12 15h5" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
                          }
                          @case ('servers') {
                            <rect x="3" y="4" width="18" height="6" rx="1.5" fill="none" stroke="currentColor" stroke-width="1.8" />
                            <rect x="3" y="14" width="18" height="6" rx="1.5" fill="none" stroke="currentColor" stroke-width="1.8" />
                            <circle cx="7" cy="7" r="1" fill="currentColor" />
                            <circle cx="7" cy="17" r="1" fill="currentColor" />
                          }
                          @case ('users') {
                            <circle cx="9" cy="8" r="3.2" fill="none" stroke="currentColor" stroke-width="1.8" />
                            <path d="M3.5 19a5.5 5.5 0 0 1 11 0" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
                            <circle cx="17" cy="9" r="2.3" fill="none" stroke="currentColor" stroke-width="1.6" />
                            <path d="M16.5 19h4a3.5 3.5 0 0 0-3.5-3.5" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
                          }
                          @case ('profiles') {
                            <path d="M12 3l7 3v5c0 4.5-3 8-7 10-4-2-7-5.5-7-10V6l7-3z" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" />
                            <path d="M9.5 12l1.8 1.8L15 10" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
                          }
                          @case ('groups') {
                            <path d="M12 4l8 4-8 4-8-4 8-4z" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" />
                            <path d="M4 12l8 4 8-4M4 16l8 4 8-4" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
                          }
                          @case ('audit') {
                            <rect x="5" y="4" width="14" height="17" rx="2" fill="none" stroke="currentColor" stroke-width="1.8" />
                            <path d="M9 4V3h6v1M9 10h6M9 14h6M9 18h4" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
                          }
                        }
                      </svg>
                      <span>{{ item.label }}</span>
                    </a>
                  </li>
                }
              </ul>
            </section>
          }
        </nav>
        <p class="version">Versão {{ version }}</p>
      </aside>

      <main><router-outlet /></main>
    </div>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      height: 100%;
      min-height: 0;
    }

    .bar {
      display: flex;
      align-items: center;
      gap: 12px;
      height: 52px;
      padding: 0 16px 0 12px;
      background: var(--lt-petrol);
      color: #e8f0f4;
      flex: none;
      border-bottom: 1px solid #091d26;
    }

    .sidebar-toggle,
    .theme-toggle {
      display: inline-grid;
      place-items: center;
      width: 34px;
      height: 34px;
      padding: 0;
      color: #c4d3db;
      background: transparent;
      border: 0;
      border-radius: 6px;
      cursor: pointer;
      transition: background-color 120ms, color 120ms;
    }

    .theme-toggle {
      margin-left: auto;
    }

    .sidebar-toggle:hover,
    .theme-toggle:hover {
      background: var(--lt-petrol-2);
      color: #ffffff;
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

    .who {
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

    .who:hover {
      background: var(--lt-petrol-2);
    }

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

    .name {
      font-size: 0.9rem;
    }

    .caret {
      color: #9fb4c0;
    }

    .menu-head {
      display: flex;
      align-items: center;
      padding: 8px 12px 10px;
      margin-bottom: 4px;
      border-bottom: 1px solid var(--lt-line);
      small {
        color: var(--lt-ink-soft);
      }
    }

    .menu-user {
      display: flex;
      flex-direction: column;
    }

    .menu-icon {
      flex: none;
      margin-right: 12px;
      color: var(--lt-ink-soft);
    }

    .workspace {
      flex: 1;
      min-height: 0;
      display: flex;
      position: relative;
    }

    .sidebar {
      flex: none;
      display: flex;
      flex-direction: column;
      width: 236px;
      background: var(--lt-paper);
      border-right: 1px solid var(--lt-line);
      box-sizing: border-box;
    }

    .version {
      flex: none;
      margin: 0;
      padding: 10px 20px;
      font-size: 0.78rem;
      color: var(--lt-ink-soft);
      border-top: 1px solid var(--lt-line);
    }

    .nav {
      flex: 1;
      min-height: 0;
      overflow-y: auto;
      padding: 14px 10px 20px;
      display: flex;
      flex-direction: column;
      gap: 18px;
    }

    .nav-group {
      display: flex;
      flex-direction: column;
      gap: 4px;
    }

    .nav-group + .nav-group {
      padding-top: 14px;
      border-top: 1px solid var(--lt-line);
    }

    .nav-group-title {
      margin: 0 0 2px;
      padding: 0 10px;
      font-size: 0.7rem;
      font-weight: 650;
      letter-spacing: 0.06em;
      text-transform: uppercase;
      color: var(--lt-ink-soft);
    }

    .nav-list {
      list-style: none;
      margin: 0;
      padding: 0;
      display: flex;
      flex-direction: column;
      gap: 2px;
    }

    .nav-item {
      display: flex;
      align-items: center;
      gap: 10px;
      padding: 8px 10px;
      color: var(--lt-ink);
      text-decoration: none;
      font-size: 0.92rem;
      font-weight: 520;
      border-left: 3px solid transparent;
      border-radius: 6px;
      transition: background-color 120ms, color 120ms;
    }

    .nav-icon {
      flex: none;
      color: var(--lt-ink-soft);
      transition: color 120ms;
    }

    .nav-item:hover {
      background: var(--lt-concrete);
    }

    .nav-item:hover .nav-icon {
      color: var(--lt-ink);
    }

    .nav-item.active {
      background: var(--lt-active);
      border-left-color: var(--lt-signal);
      color: var(--lt-ink);
      font-weight: 640;
    }

    .nav-item.active .nav-icon {
      color: var(--lt-signal);
    }

    .scrim {
      display: none;
    }

    main {
      flex: 1;
      min-width: 0;
      min-height: 0;
      overflow: auto;
    }

    @media (min-width: 901px) {
      :host(.sidebar-collapsed) .sidebar {
        display: none;
      }
    }

    @media (max-width: 900px) {
      .bar {
        gap: 8px;
        padding: 0 10px;
      }

      .name,
      .caret {
        display: none;
      }

      .scrim {
        display: block;
        position: fixed;
        inset: 52px 0 0;
        z-index: 20;
        background: rgba(8, 20, 27, 0.45);
      }

      .sidebar {
        display: none;
        position: fixed;
        top: 52px;
        bottom: 0;
        left: 0;
        z-index: 21;
        width: min(260px, 82vw);
        box-shadow: 8px 0 24px rgba(0, 0, 0, 0.18);
      }

      :host(.sidebar-mobile-open) .sidebar {
        display: flex;
      }
    }
  `,
})
export class ShellComponent {
  protected readonly auth = inject(AuthService);
  protected readonly router = inject(Router);
  protected readonly changelog = inject(ChangelogService);
  private readonly tutorial = inject(TutorialService);
  protected readonly theme = inject(ThemeService);
  protected readonly version = APP_VERSION;

  protected readonly sidebarCollapsed = signal(localStorage.getItem(SIDEBAR_KEY) === '1');
  protected readonly mobileOpen = signal(false);

  constructor() {
    if (this.auth.consumeLogin()) {
      // no primeiro acesso só o tutorial; as novidades ficam para o próximo login
      if (this.auth.user()?.tutorialSeen) this.changelog.showPending();
      else this.tutorial.showFirst();
    }
    inject(DestroyRef).onDestroy(() => {
      this.changelog.close();
      this.tutorial.close();
    });
  }

  protected openTutorial(): void {
    // as novidades podem ainda estar carregando e abririam por cima
    this.changelog.close();
    this.tutorial.show();
  }

  protected sidebarExpanded(): boolean {
    return this.isNarrowViewport() ? this.mobileOpen() : !this.sidebarCollapsed();
  }

  protected readonly visibleGroups = computed<NavGroup[]>(() => {
    const admin = this.auth.isAdmin();
    return NAV_GROUPS.map((g) => ({
      label: g.label,
      items: g.items.filter((item) => !item.adminOnly || admin),
    })).filter((g) => g.items.length > 0);
  });

  protected toggleSidebar(): void {
    if (this.isNarrowViewport()) {
      this.mobileOpen.update((v) => !v);
      return;
    }
    const next = !this.sidebarCollapsed();
    this.sidebarCollapsed.set(next);
    localStorage.setItem(SIDEBAR_KEY, next ? '1' : '0');
  }

  protected closeMobileSidebar(): void {
    this.mobileOpen.set(false);
  }

  protected initial(): string {
    return (this.auth.user()?.username ?? '?').charAt(0);
  }

  protected sair(): void {
    this.auth.logout().subscribe({
      complete: () => void this.router.navigateByUrl('/login'),
      error: () => void this.router.navigateByUrl('/login'),
    });
  }

  private isNarrowViewport(): boolean {
    return typeof window !== 'undefined' && typeof window.matchMedia === 'function' && window.matchMedia(MOBILE_QUERY).matches;
  }
}
