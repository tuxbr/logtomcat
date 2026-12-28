import { TestBed } from '@angular/core/testing';
import { Component, provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Router, provideRouter } from '@angular/router';
import { AuthService } from './core/auth.service';
import { ChangelogService } from './changelog/changelog.service';
import { Role } from './core/models';
import { APP_VERSION } from './core/version';
import { ShellComponent } from './shell.component';
import { TutorialService } from './tutorial/tutorial.service';

describe('ShellComponent', () => {
  beforeEach(() => localStorage.clear());

  async function setup(role: Role = 'LEITOR', extraRoutes: { path: string; component: any }[] = []) {
    TestBed.configureTestingModule({
      imports: [ShellComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideRouter(extraRoutes),
        provideHttpClient(),
        provideHttpClientTesting(),
      ],
    });
    TestBed.inject(AuthService).user.set({ username: 'ana', role, profiles: [], mustChangePassword: false, tutorialSeen: true });
    const fixture = TestBed.createComponent(ShellComponent);
    await fixture.whenStable();
    return { fixture, el: fixture.nativeElement as HTMLElement };
  }

  it('menu do usuário tem link "Trocar senha" para /trocar-senha levando a URL atual', async () => {
    const { fixture, el } = await setup('LEITOR');
    (el.querySelector('button[aria-label="Menu do usuário"]') as HTMLButtonElement).click();
    await fixture.whenStable();
    const link = Array.from(document.querySelectorAll('.mat-mdc-menu-panel a')).find(
      (a) => a.textContent?.trim() === 'Trocar senha',
    );
    expect(link).toBeDefined();
    expect(link!.getAttribute('href')).toBe('/trocar-senha?voltar=%2F');
  });

  it('link "Trocar senha" acompanha a navegação', async () => {
    @Component({ template: 'grupos' })
    class Dummy {}
    const { fixture, el } = await setup('LEITOR', [{ path: 'admin/grupos', component: Dummy }]);
    await TestBed.inject(Router).navigateByUrl('/admin/grupos');
    await fixture.whenStable();
    (el.querySelector('button[aria-label="Menu do usuário"]') as HTMLButtonElement).click();
    await fixture.whenStable();
    const link = Array.from(document.querySelectorAll('.mat-mdc-menu-panel a')).find(
      (a) => a.textContent?.trim() === 'Trocar senha',
    );
    expect(link!.getAttribute('href')).toBe('/trocar-senha?voltar=%2Fadmin%2Fgrupos');
  });

  /** Faz um login e recria o painel, como no uso real. */
  async function loginAgain(tutorialSeen: boolean) {
    const { fixture } = await setup();
    fixture.destroy();
    const http = TestBed.inject(HttpTestingController);
    const showFirst = vi.spyOn(TestBed.inject(TutorialService), 'showFirst').mockReturnValue();
    TestBed.inject(AuthService).login('ana', 'segredo123').subscribe();
    http
      .expectOne('/api/auth/login')
      .flush({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: false, tutorialSeen });
    TestBed.createComponent(ShellComponent);
    return { http, showFirst };
  }

  async function openUserMenu() {
    const { fixture, el } = await setup();
    (el.querySelector('button[aria-label="Menu do usuário"]') as HTMLButtonElement).click();
    await fixture.whenStable();
    return Array.from(document.querySelectorAll('.mat-mdc-menu-panel [mat-menu-item]')) as HTMLElement[];
  }

  it('primeiro login abre o tutorial e não busca novidades', async () => {
    const { http, showFirst } = await loginAgain(false);
    expect(showFirst).toHaveBeenCalledOnce();
    http.expectNone('/api/changelog');
  });

  it('quem já viu o tutorial recebe as novidades', async () => {
    const { http, showFirst } = await loginAgain(true);
    expect(showFirst).not.toHaveBeenCalled();
    http.expectOne('/api/changelog');
  });

  it('sem login recente não abre o tutorial nem busca novidades', async () => {
    const { fixture } = await setup();
    fixture.destroy();
    TestBed.inject(AuthService).user.update((u) => u && { ...u, tutorialSeen: false });
    const showFirst = vi.spyOn(TestBed.inject(TutorialService), 'showFirst').mockReturnValue();
    TestBed.createComponent(ShellComponent);
    expect(showFirst).not.toHaveBeenCalled();
    TestBed.inject(HttpTestingController).expectNone('/api/changelog');
  });

  it('menu do usuário tem "Novidades", que mostra todas', async () => {
    const items = await openUserMenu();
    const showAll = vi.spyOn(TestBed.inject(ChangelogService), 'showAll').mockReturnValue();
    expect(items.map((i) => i.textContent?.trim())).toEqual(['Tutorial', 'Novidades', 'Trocar senha', 'Sair']);
    items[1].click();
    expect(showAll).toHaveBeenCalledOnce();
  });

  it('"Tutorial" no menu cancela as novidades e abre sem gravar', async () => {
    const items = await openUserMenu();
    const calls: string[] = [];
    vi.spyOn(TestBed.inject(ChangelogService), 'close').mockImplementation(() => void calls.push('close'));
    vi.spyOn(TestBed.inject(TutorialService), 'show').mockImplementation(() => void calls.push('show'));
    const showFirst = vi.spyOn(TestBed.inject(TutorialService), 'showFirst').mockReturnValue();
    items[0].click();
    expect(calls).toEqual(['close', 'show']);
    expect(showFirst).not.toHaveBeenCalled();
  });

  it('ao sair do painel fecha o tutorial', async () => {
    const { fixture } = await setup();
    const close = vi.spyOn(TestBed.inject(TutorialService), 'close');
    fixture.destroy();
    expect(close).toHaveBeenCalledOnce();
  });

  it('ao sair do painel fecha as novidades', async () => {
    const { fixture } = await setup();
    const close = vi.spyOn(TestBed.inject(ChangelogService), 'close');
    fixture.destroy();
    expect(close).toHaveBeenCalledOnce();
  });

  it('sidebar exibe opções agrupadas por tipo para administrador', async () => {
    const { el } = await setup('ADMIN');
    const groups = Array.from(el.querySelectorAll('.sidebar .nav-group')).map((g) => ({
      title: g.querySelector('.nav-group-title')?.textContent?.trim(),
      items: Array.from(g.querySelectorAll('.nav-item')).map((a) => ({
        label: a.textContent?.trim(),
        href: a.getAttribute('href'),
      })),
    }));
    expect(groups).toEqual([
      {
        title: 'Monitoramento',
        items: [{ label: 'Visualizador', href: '/' }],
      },
      {
        title: 'Infraestrutura',
        items: [{ label: 'Servidores', href: '/admin/servidores' }],
      },
      {
        title: 'Controle de acesso',
        items: [
          { label: 'Usuários', href: '/admin/usuarios' },
          { label: 'Perfis', href: '/admin/perfis' },
          { label: 'Grupos', href: '/admin/grupos' },
        ],
      },
      {
        title: 'Governança',
        items: [{ label: 'Auditoria', href: '/admin/auditoria' }],
      },
    ]);
  });

  it('sidebar mostra a versão do painel', async () => {
    const { el } = await setup();
    expect(el.querySelector('.sidebar .version')?.textContent).toBe(`Versão ${APP_VERSION}`);
  });

  it('sidebar exibe apenas o grupo de monitoramento para leitor', async () => {
    const { el } = await setup('LEITOR');
    const titles = Array.from(el.querySelectorAll('.sidebar .nav-group-title')).map((t) => t.textContent?.trim());
    const labels = Array.from(el.querySelectorAll('.sidebar .nav-item')).map((a) => a.textContent?.trim());
    expect(titles).toEqual(['Monitoramento']);
    expect(labels).toEqual(['Visualizador']);
  });

  it('botão de toggle esconde e apresenta a sidebar lembrando a preferência', async () => {
    const { fixture, el } = await setup('ADMIN');
    const toggle = el.querySelector('.sidebar-toggle') as HTMLButtonElement;
    expect(el.classList.contains('sidebar-collapsed')).toBe(false);
    expect(toggle.getAttribute('aria-expanded')).toBe('true');

    toggle.click();
    await fixture.whenStable();
    expect(el.classList.contains('sidebar-collapsed')).toBe(true);
    expect(toggle.getAttribute('aria-expanded')).toBe('false');
    expect(localStorage.getItem('lt.sidebarCollapsed')).toBe('1');

    toggle.click();
    await fixture.whenStable();
    expect(el.classList.contains('sidebar-collapsed')).toBe(false);
    expect(toggle.getAttribute('aria-expanded')).toBe('true');
    expect(localStorage.getItem('lt.sidebarCollapsed')).toBe('0');
  });

  it('inicia com sidebar recolhida quando salvo no localStorage', async () => {
    localStorage.setItem('lt.sidebarCollapsed', '1');
    const { el } = await setup('ADMIN');
    expect(el.classList.contains('sidebar-collapsed')).toBe(true);
  });

  it('abre no modo claro quando não há escolha salva', async () => {
    const { el } = await setup();
    expect(document.documentElement.dataset['theme']).toBe('light');
    expect(el.querySelector('.theme-toggle')?.getAttribute('aria-label')).toBe('Ativar modo escuro');
  });

  it('botão de tema alterna o modo escuro lembrando a preferência', async () => {
    const { fixture, el } = await setup();
    const toggle = el.querySelector('.theme-toggle') as HTMLButtonElement;

    toggle.click();
    await fixture.whenStable();
    expect(document.documentElement.dataset['theme']).toBe('dark');
    expect(localStorage.getItem('lt.theme')).toBe('dark');
    expect(toggle.getAttribute('aria-label')).toBe('Ativar modo claro');

    toggle.click();
    await fixture.whenStable();
    expect(document.documentElement.dataset['theme']).toBe('light');
    expect(localStorage.getItem('lt.theme')).toBe('light');
  });

  it('modo escuro continua ativo depois do logout e ao abrir o painel de novo', async () => {
    localStorage.setItem('lt.theme', 'dark');
    const { fixture, el } = await setup();
    expect(document.documentElement.dataset['theme']).toBe('dark');
    expect(el.querySelector('.theme-toggle')?.getAttribute('aria-label')).toBe('Ativar modo claro');

    TestBed.inject(AuthService).logout().subscribe();
    TestBed.inject(HttpTestingController).expectOne('/api/auth/logout').flush(null);
    fixture.destroy();
    expect(localStorage.getItem('lt.theme')).toBe('dark');
    expect(document.documentElement.dataset['theme']).toBe('dark');
  });
});
