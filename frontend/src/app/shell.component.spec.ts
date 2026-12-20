import { TestBed } from '@angular/core/testing';
import { Component, provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { Router, provideRouter } from '@angular/router';
import { AuthService } from './core/auth.service';
import { ShellComponent } from './shell.component';

describe('ShellComponent', () => {
  it('menu do usuário tem link "Trocar senha" para /trocar-senha levando a URL atual', async () => {
    TestBed.configureTestingModule({
      imports: [ShellComponent],
      providers: [provideZonelessChangeDetection(), provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
    });
    TestBed.inject(AuthService).user.set({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: false });
    const fixture = TestBed.createComponent(ShellComponent);
    await fixture.whenStable();
    ((fixture.nativeElement as HTMLElement).querySelector('button[aria-label="Menu do usuário"]') as HTMLButtonElement).click();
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
    TestBed.configureTestingModule({
      imports: [ShellComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideRouter([{ path: 'admin/grupos', component: Dummy }]),
        provideHttpClient(),
        provideHttpClientTesting(),
      ],
    });
    TestBed.inject(AuthService).user.set({ username: 'ana', role: 'LEITOR', profiles: [], mustChangePassword: false });
    const fixture = TestBed.createComponent(ShellComponent);
    await fixture.whenStable();
    await TestBed.inject(Router).navigateByUrl('/admin/grupos');
    await fixture.whenStable();
    ((fixture.nativeElement as HTMLElement).querySelector('button[aria-label="Menu do usuário"]') as HTMLButtonElement).click();
    await fixture.whenStable();
    const link = Array.from(document.querySelectorAll('.mat-mdc-menu-panel a')).find(
      (a) => a.textContent?.trim() === 'Trocar senha',
    );
    expect(link!.getAttribute('href')).toBe('/trocar-senha?voltar=%2Fadmin%2Fgrupos');
  });
});
