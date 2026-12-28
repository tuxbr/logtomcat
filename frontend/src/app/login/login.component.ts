import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { AuthService } from '../core/auth.service';
import { BrandMarkComponent } from '../core/brand-mark';
import { APP_VERSION } from '../core/version';

@Component({
  selector: 'app-login',
  imports: [MatFormFieldModule, MatInputModule, MatButtonModule, BrandMarkComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form class="card" (submit)="submit($event)">
      <div class="mark"><app-brand-mark [size]="26" /> <span>Logs Monitor</span></div>
      <h1>Entrar no painel</h1>
      <p class="hint">Use o usuário criado pelo administrador do painel.</p>
      <mat-form-field appearance="outline">
        <mat-label>Usuário</mat-label>
        <svg matPrefix class="field-icon" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
          <circle cx="12" cy="8" r="4" fill="none" stroke="currentColor" stroke-width="1.8" />
          <path d="M4.5 20a7.5 7.5 0 0 1 15 0" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
        </svg>
        <input matInput name="username" autocomplete="username" required
               [value]="username()" (input)="username.set(value($event))" />
      </mat-form-field>
      <mat-form-field appearance="outline">
        <mat-label>Senha</mat-label>
        <svg matPrefix class="field-icon" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
          <rect x="5" y="11" width="14" height="10" rx="2" fill="none" stroke="currentColor" stroke-width="1.8" />
          <path d="M8 11V7a4 4 0 0 1 8 0v4M12 15v2" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
        </svg>
        <input matInput type="password" name="password" autocomplete="current-password" required
               [value]="password()" (input)="password.set(value($event))" />
      </mat-form-field>
      @if (error()) {
        <p class="error" role="alert">{{ error() }}</p>
      }
      <button mat-flat-button type="submit" class="go" [disabled]="!canSubmit()">
        {{ busy() ? 'Entrando…' : 'Entrar' }}
      </button>
      <p class="version">Versão {{ version }}</p>
    </form>
  `,
  styles: `
    :host {
      display: grid;
      place-items: center;
      min-height: 100%;
      padding: 24px;
      box-sizing: border-box;
      background: var(--lt-petrol) url('/login-bg.svg') center / cover no-repeat;
    }
    .card {
      width: 100%;
      max-width: 380px;
      box-sizing: border-box;
      display: flex;
      flex-direction: column;
      gap: 6px;
      padding: 32px 32px 28px;
      background: var(--lt-paper);
      border: 1px solid light-dark(rgba(255, 255, 255, 0.5), var(--lt-line));
      border-radius: 14px;
      box-shadow: 0 24px 60px -20px rgba(0, 0, 0, 0.55);
    }
    .mark {
      display: flex;
      align-items: center;
      gap: 10px;
      color: light-dark(var(--lt-petrol), var(--lt-ink));
      font-weight: 640;
      margin-bottom: 22px;
    }
    h1 { font-size: 1.6rem; font-weight: 640; letter-spacing: -0.015em; margin: 0; }
    .hint { color: var(--lt-ink-soft); margin: 2px 0 18px; }
    .field-icon { display: block; margin: 0 10px 0 14px; color: var(--lt-ink-soft); }
    .error {
      margin: 0 0 6px;
      padding: 8px 12px;
      border-radius: 8px;
      background: var(--lt-error-bg);
      color: var(--lt-error-ink);
      border: 1px solid var(--lt-error-line);
      font-size: 0.9rem;
    }
    .go { height: 44px; margin-top: 6px; }
    .version { margin: 14px 0 0; text-align: center; font-size: 0.8rem; color: var(--lt-ink-soft); }
  `,
})
export class LoginComponent {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  protected readonly version = APP_VERSION;

  protected readonly username = signal('');
  protected readonly password = signal('');
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly canSubmit = computed(
    () => !this.busy() && this.username().trim() !== '' && this.password() !== '',
  );

  protected value(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected submit(e: Event): void {
    e.preventDefault();
    if (!this.canSubmit()) return;
    this.busy.set(true);
    this.error.set(null);
    this.auth.login(this.username().trim(), this.password()).subscribe({
      next: () => void this.router.navigateByUrl('/'),
      error: (err: unknown) => {
        this.busy.set(false);
        this.error.set(
          err instanceof HttpErrorResponse && err.status === 401
            ? 'Usuário ou senha inválidos'
            : 'Não foi possível entrar. Tente novamente.',
        );
      },
    });
  }
}
