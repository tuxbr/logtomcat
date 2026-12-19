import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { AuthService } from '../core/auth.service';
import { BrandMarkComponent } from '../core/brand-mark';

/** Linhas ilustrativas do painel de abertura. */
const FEED = [
  { time: '08:00:12.731', level: '', label: 'INFO   ', text: 'Server startup in [9750] milliseconds' },
  { time: '09:14:27.355', level: 'warn', label: 'WARNING', text: 'Character decoding failed. Parameter [nome] ignored.' },
  { time: '10:02:48.903', level: 'sev', label: 'SEVERE ', text: 'Servlet.service() for servlet [dispatcher] threw exception' },
  { time: '10:02:49.010', level: '', label: 'INFO   ', text: 'Deployment of web application archive has finished' },
  { time: '10:15:33.451', level: '', label: 'INFO   ', text: 'Starting ProtocolHandler ["http-nio-8080"]' },
];

@Component({
  selector: 'app-login',
  imports: [MatFormFieldModule, MatInputModule, MatButtonModule, BrandMarkComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="intro" aria-hidden="true">
      <div class="mark"><app-brand-mark [size]="30" /> <span>Logs do Tomcat</span></div>
      <p class="pitch">O catalina.log de todos os servidores, sem abrir SSH.</p>
      <div class="feed">
        @for (l of feed; track $index) {
          <div class="feed-line" [class]="l.level" [style.animation-delay.ms]="300 + $index * 260">
            <span class="t">{{ l.time }}</span> <span class="lv">{{ l.label }}</span> {{ l.text }}
          </div>
        }
      </div>
    </section>

    <section class="panel">
      <form (submit)="submit($event)">
        <h1>Entrar no painel</h1>
        <p class="hint">Use o usuário criado pelo administrador do painel.</p>
        <mat-form-field appearance="outline">
          <mat-label>Usuário</mat-label>
          <input matInput name="username" autocomplete="username" required
                 [value]="username()" (input)="username.set(value($event))" />
        </mat-form-field>
        <mat-form-field appearance="outline">
          <mat-label>Senha</mat-label>
          <input matInput type="password" name="password" autocomplete="current-password" required
                 [value]="password()" (input)="password.set(value($event))" />
        </mat-form-field>
        @if (error()) {
          <p class="error" role="alert">{{ error() }}</p>
        }
        <button mat-flat-button type="submit" class="go" [disabled]="!canSubmit()">
          {{ busy() ? 'Entrando…' : 'Entrar' }}
        </button>
      </form>
    </section>
  `,
  styles: `
    :host {
      display: grid;
      grid-template-columns: minmax(0, 1.1fr) minmax(360px, 1fr);
      min-height: 100%;
    }
    .intro {
      background: var(--lt-petrol);
      color: #e8f0f4;
      padding: 48px 56px;
      display: flex;
      flex-direction: column;
      gap: 28px;
      overflow: hidden;
    }
    .mark { display: flex; align-items: center; gap: 12px; font-weight: 640; font-size: 1.1rem; }
    .pitch {
      margin: auto 0 0;
      font-size: clamp(2rem, 3.4vw, 3.1rem);
      line-height: 1.08;
      font-weight: 600;
      font-stretch: 92%;
      letter-spacing: -0.015em;
      max-width: 16ch;
    }
    .feed {
      font-family: var(--lt-mono);
      font-size: 12px;
      line-height: 22px;
      color: var(--lt-screen-text);
      white-space: pre;
      margin-bottom: auto;
      mask-image: linear-gradient(90deg, #000 70%, transparent);
    }
    .feed-line {
      border-left: 3px solid transparent;
      padding-left: 10px;
      opacity: 0;
      animation: arrive 360ms ease-out forwards;
    }
    .feed-line .t { color: var(--lt-screen-dim); margin-right: 1.2ch; }
    .feed-line .lv { display: inline-block; width: 8ch; }
    .feed-line.sev { color: var(--lt-severe); border-left-color: var(--lt-severe); }
    .feed-line.warn { color: var(--lt-warning); border-left-color: var(--lt-warning); }
    @keyframes arrive {
      from { opacity: 0; transform: translateY(6px); }
      to { opacity: 1; transform: none; }
    }
    .panel {
      display: grid;
      place-items: center;
      padding: 40px 24px;
      background: var(--lt-paper);
    }
    form { width: 100%; max-width: 340px; display: flex; flex-direction: column; gap: 6px; }
    h1 { font-size: 1.7rem; font-weight: 640; letter-spacing: -0.015em; margin: 0; }
    .hint { color: var(--lt-ink-soft); margin: 2px 0 18px; }
    .error {
      margin: 0 0 6px;
      padding: 8px 12px;
      border-radius: 8px;
      background: #fde8e7;
      color: #8c1d18;
      border: 1px solid #f6c4c0;
      font-size: 0.9rem;
    }
    .go { height: 44px; margin-top: 6px; }
    @media (max-width: 860px) {
      :host { grid-template-columns: 1fr; }
      .intro { padding: 28px 24px; gap: 16px; }
      .pitch { margin: 0; font-size: 1.8rem; }
      .feed { display: none; }
    }
  `,
})
export class LoginComponent {
  protected readonly feed = FEED;
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);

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
