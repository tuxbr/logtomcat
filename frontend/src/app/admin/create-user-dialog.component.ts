import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { ApiService } from '../core/api.service';
import { AppUserRow, Profile } from '../core/models';
import { adminErrorMessage } from './admin-errors';

const MIN_PASSWORD = 8;

export interface CreateUserDialogData {
  profiles: Profile[];
}

/** Modal de criação de usuário com os campos de identificação, senha e perfis. */
@Component({
  selector: 'app-create-user-dialog',
  imports: [
    MatDialogModule,
    MatButtonModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>Novo usuário</h2>
    <form (submit)="create(); $event.preventDefault()">
      <mat-dialog-content class="body">
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Login</mat-label>
          <input matInput required autocomplete="off" [value]="username()" (input)="username.set(val($event))" />
        </mat-form-field>
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Nome</mat-label>
          <input matInput required maxlength="150" autocomplete="off" [value]="fullName()" (input)="fullName.set(val($event))" />
        </mat-form-field>
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Senha (mín. 8)</mat-label>
          <input matInput type="password" autocomplete="new-password" [value]="password()" (input)="password.set(val($event))" />
        </mat-form-field>
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Perfis</mat-label>
          <mat-select multiple [value]="profileIds()" (selectionChange)="profileIds.set($event.value)">
            @for (p of data.profiles; track p.id) {
              <mat-option [value]="p.id">{{ p.name }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
        <mat-checkbox [checked]="mustChange()" (change)="mustChange.set($event.checked)">
          Obrigar troca de senha no próximo login
        </mat-checkbox>
        @if (error(); as err) {
          <p class="msg" role="alert">{{ err }}</p>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <button mat-button type="button" [disabled]="creating()" (click)="cancel()">Cancelar</button>
        <button mat-flat-button type="submit" [disabled]="!canCreate()">Criar usuário</button>
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    .body { display: flex; flex-direction: column; gap: 12px; padding-top: 8px; width: 420px; max-width: 100%; box-sizing: border-box; }
    .msg { margin: 0; padding: 6px 10px; border-radius: 4px; background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); }
  `,
})
export class CreateUserDialogComponent {
  protected readonly data = inject<CreateUserDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<CreateUserDialogComponent, AppUserRow>>(MatDialogRef);
  private readonly api = inject(ApiService);

  protected readonly username = signal('');
  protected readonly fullName = signal('');
  protected readonly password = signal('');
  protected readonly profileIds = signal<number[]>([]);
  protected readonly mustChange = signal(false);
  protected readonly creating = signal(false);
  protected readonly error = signal<string | null>(null);

  protected readonly canCreate = computed(
    () =>
      !this.creating() &&
      this.fullName().trim() !== '' &&
      this.username().trim() !== '' &&
      this.password().length >= MIN_PASSWORD,
  );

  protected val(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected cancel(): void {
    if (this.creating()) return;
    this.ref.close(undefined);
  }

  protected create(): void {
    if (!this.canCreate()) return;
    this.creating.set(true);
    this.error.set(null);
    this.api
      .createUser({
        username: this.username().trim(),
        fullName: this.fullName().trim(),
        password: this.password(),
        profileIds: this.profileIds(),
        mustChangePassword: this.mustChange(),
      })
      .subscribe({
        next: (u) => {
          this.creating.set(false);
          this.ref.close(u);
        },
        error: (err: unknown) => {
          this.creating.set(false);
          this.error.set(adminErrorMessage(err));
        },
      });
  }
}
