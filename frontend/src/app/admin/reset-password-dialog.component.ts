import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';

const MIN_PASSWORD = 8;

export interface ResetPasswordResult {
  password: string;
  mustChangePassword: boolean;
}

/** Redefinição de senha pelo administrador, com a opção de obrigar a troca no próximo login (desmarcada). */
@Component({
  selector: 'app-reset-password-dialog',
  imports: [MatDialogModule, MatButtonModule, MatCheckboxModule, MatFormFieldModule, MatInputModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>Redefinir senha de {{ data.username }}</h2>
    <mat-dialog-content class="body">
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Nova senha (mín. 8)</mat-label>
        <input matInput type="password" autocomplete="new-password" [value]="password()" (input)="password.set(val($event))" />
      </mat-form-field>
      <mat-checkbox [checked]="mustChange()" (change)="mustChange.set($event.checked)">
        Obrigar troca de senha no próximo login
      </mat-checkbox>
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" (click)="cancel()">Cancelar</button>
      <button mat-flat-button type="button" [disabled]="!valid()" (click)="confirm()">Redefinir</button>
    </mat-dialog-actions>
  `,
  styles: `
    .body { display: flex; flex-direction: column; gap: 8px; padding-top: 8px; min-width: 320px; }
  `,
})
export class ResetPasswordDialogComponent {
  protected readonly data = inject<{ username: string }>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<ResetPasswordDialogComponent, ResetPasswordResult>>(MatDialogRef);

  protected readonly password = signal('');
  protected readonly mustChange = signal(false);
  protected readonly valid = computed(() => this.password().length >= MIN_PASSWORD);

  protected val(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected cancel(): void {
    this.ref.close(undefined);
  }

  protected confirm(): void {
    if (!this.valid()) return;
    this.ref.close({ password: this.password(), mustChangePassword: this.mustChange() });
  }
}
