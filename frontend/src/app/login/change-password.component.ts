import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { AuthService } from '../core/auth.service';
import { BrandMarkComponent } from '../core/brand-mark';

const MIN_PASSWORD = 8;

/** Troca da própria senha: obrigatória (usuário marcado pelo administrador) ou voluntária (link do cabeçalho). */
@Component({
  selector: 'app-change-password',
  imports: [MatFormFieldModule, MatInputModule, MatButtonModule, BrandMarkComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form class="card" (submit)="submit($event)">
      <div class="mark"><app-brand-mark [size]="26" /> <span>Logs Monitor</span></div>
      <h1>Trocar senha</h1>
      <p class="hint">{{ forced() ? 'Defina uma nova senha para continuar.' : 'Escolha uma nova senha.' }}</p>
      <mat-form-field appearance="outline">
        <mat-label>Senha atual</mat-label>
        <input matInput type="password" name="currentPassword" autocomplete="current-password" required
               [value]="currentPassword()" (input)="currentPassword.set(value($event))" />
      </mat-form-field>
      <mat-form-field appearance="outline">
        <mat-label>Nova senha (mín. 8)</mat-label>
        <input matInput type="password" name="newPassword" autocomplete="new-password" required
               [value]="newPassword()" (input)="newPassword.set(value($event))" />
      </mat-form-field>
      <mat-form-field appearance="outline">
        <mat-label>Confirme a nova senha</mat-label>
        <input matInput type="password" name="confirm" autocomplete="new-password" required
               [value]="confirm()" (input)="confirm.set(value($event))" />
      </mat-form-field>
      @if (mismatch()) {
        <p class="warn">As senhas não conferem.</p>
      }
      @if (error()) {
        <p class="error" role="alert">{{ error() }}</p>
      }
      <button mat-flat-button type="submit" class="go" [disabled]="!canSubmit()">
        {{ busy() ? 'Salvando…' : 'Salvar nova senha' }}
      </button>
      @if (forced()) {
        <button mat-button type="button" class="alt" (click)="sair()">Sair</button>
      } @else {
        <button mat-button type="button" class="alt" (click)="cancelar()">Cancelar</button>
      }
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
    .alt { margin-top: 2px; }
    .warn { margin: -2px 0 4px; color: var(--lt-error-ink); font-size: 0.85rem; }
  `,

})
export class ChangePasswordComponent {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  protected readonly forced = computed(() => this.auth.user()?.mustChangePassword === true);
  protected readonly currentPassword = signal('');
  protected readonly newPassword = signal('');
  protected readonly confirm = signal('');
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly mismatch = computed(() => this.confirm() !== '' && this.confirm() !== this.newPassword());
  protected readonly canSubmit = computed(
    () =>
      !this.busy() &&
      this.currentPassword() !== '' &&
      this.newPassword().length >= MIN_PASSWORD &&
      this.newPassword() === this.confirm(),
  );

  protected value(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected submit(e: Event): void {
    e.preventDefault();
    if (!this.canSubmit()) return;
    this.busy.set(true);
    this.error.set(null);
    this.auth.changePassword(this.currentPassword(), this.newPassword()).subscribe({
      next: () => void this.router.navigateByUrl('/'),
      error: (err: unknown) => {
        this.busy.set(false);
        this.error.set(message(err));
      },
    });
  }

  protected sair(): void {
    this.auth.logout().subscribe({
      complete: () => void this.router.navigateByUrl('/login'),
      error: () => void this.router.navigateByUrl('/login'),
    });
  }

  /** Volta para a página de origem; só aceita caminho interno, para o parâmetro não virar redirecionamento externo. */
  protected cancelar(): void {
    const back = this.route.snapshot.queryParamMap.get('voltar');
    const safe = back !== null && back.startsWith('/') && !back.startsWith('//') && !back.startsWith('/\\');
    void this.router.navigateByUrl(safe ? back : '/');
  }
}

function message(err: unknown): string {
  const code = err instanceof HttpErrorResponse ? err.error?.error : undefined;
  if (code === 'INVALID_CURRENT_PASSWORD') return 'Senha atual incorreta.';
  if (code === 'SAME_PASSWORD') return 'A nova senha precisa ser diferente da atual.';
  return 'Não foi possível trocar a senha. Tente novamente.';
}
