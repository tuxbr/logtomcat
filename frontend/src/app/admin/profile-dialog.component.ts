import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { ApiService } from '../core/api.service';
import { Profile, ProfileInput } from '../core/models';
import { adminErrorMessage } from './admin-errors';

export interface ProfileDialogData {
  /** null = novo perfil. */
  profile: Profile | null;
}

/** Modal de criação e edição de perfil. */
@Component({
  selector: 'app-profile-dialog',
  imports: [MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ isEdit ? 'Editar perfil' : 'Novo perfil' }}</h2>
    <form (submit)="save(); $event.preventDefault()">
      <mat-dialog-content class="body">
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Nome</mat-label>
          <input matInput required [value]="name()" [disabled]="nameLocked" (input)="name.set(val($event))" />
        </mat-form-field>
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Descrição</mat-label>
          <input matInput [value]="description()" (input)="description.set(val($event))" />
        </mat-form-field>
        @if (error(); as err) {
          <p class="msg" role="alert">{{ err }}</p>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <button mat-button type="button" [disabled]="saving()" (click)="cancel()">Cancelar</button>
        <button mat-flat-button type="submit" [disabled]="!canSave()">Salvar</button>
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    .body { display: flex; flex-direction: column; gap: 12px; padding-top: 8px; width: 420px; max-width: 100%; box-sizing: border-box; }
    .msg { margin: 0; padding: 6px 10px; border-radius: 4px; background: var(--mat-sys-error-container); color: var(--mat-sys-on-error-container); }
  `,
})
export class ProfileDialogComponent {
  private readonly data = inject<ProfileDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<ProfileDialogComponent, Profile>>(MatDialogRef);
  private readonly api = inject(ApiService);

  protected readonly isEdit = this.data.profile !== null;
  /** O perfil de sistema só aceita edição da descrição. */
  protected readonly nameLocked = this.data.profile?.system ?? false;
  protected readonly name = signal(this.data.profile?.name ?? '');
  protected readonly description = signal(this.data.profile?.description ?? '');
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);

  protected readonly canSave = computed(() => !this.saving() && this.name().trim() !== '');

  protected val(e: Event): string {
    return (e.target as HTMLInputElement).value;
  }

  protected cancel(): void {
    if (this.saving()) return;
    this.ref.close(undefined);
  }

  protected save(): void {
    if (!this.canSave()) return;
    const body: ProfileInput = { name: this.name().trim() };
    const desc = this.description().trim();
    if (desc) body.description = desc;
    const id = this.data.profile?.id ?? null;
    const call = id === null ? this.api.createProfile(body) : this.api.updateProfile(id, body);
    this.saving.set(true);
    this.error.set(null);
    call.subscribe({
      next: (saved) => {
        this.saving.set(false);
        this.ref.close(saved);
      },
      error: (err: unknown) => {
        this.saving.set(false);
        this.error.set(adminErrorMessage(err));
      },
    });
  }
}
