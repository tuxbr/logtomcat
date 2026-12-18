import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { AuthService } from '../core/auth.service';

@Component({
  selector: 'app-login',
  imports: [MatCardModule, MatFormFieldModule, MatInputModule, MatButtonModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-card class="login">
      <mat-card-header><mat-card-title>Logs do Tomcat</mat-card-title></mat-card-header>
      <mat-card-content>
        <form (submit)="submit($event)">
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
          <button mat-flat-button type="submit" [disabled]="!canSubmit()">Entrar</button>
        </form>
      </mat-card-content>
    </mat-card>
  `,
  styles: `
    :host { display: flex; justify-content: center; padding-top: 12vh; }
    .login { width: 340px; }
    form { display: flex; flex-direction: column; gap: 4px; margin-top: 16px; }
    .error { color: var(--mat-sys-error); margin: 0 0 8px; }
  `,
})
export class LoginComponent {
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
