import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { ResetPasswordDialogComponent } from './reset-password-dialog.component';

describe('ResetPasswordDialogComponent', () => {
  async function setup() {
    const close = vi.fn();
    TestBed.configureTestingModule({
      imports: [ResetPasswordDialogComponent],
      providers: [
        provideZonelessChangeDetection(),
        { provide: MAT_DIALOG_DATA, useValue: { username: 'ana' } },
        { provide: MatDialogRef, useValue: { close } },
      ],
    });
    const fixture = TestBed.createComponent(ResetPasswordDialogComponent);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    const ok = () =>
      Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Redefinir') as HTMLButtonElement;
    const typePassword = async (v: string) => {
      const input = el.querySelector('input[type=password]') as HTMLInputElement;
      input.value = v;
      input.dispatchEvent(new Event('input'));
      await fixture.whenStable();
    };
    return { fixture, el, ok, typePassword, close };
  }

  it('mostra o usuário, checkbox desmarcado e Redefinir travado abaixo de 8', async () => {
    const { el, ok, typePassword } = await setup();
    expect(el.textContent).toContain('ana');
    expect(el.textContent).toContain('Obrigar troca de senha no próximo login');
    expect((el.querySelector('input[type=checkbox]') as HTMLInputElement).checked).toBe(false);
    expect(ok().disabled).toBe(true);
    await typePassword('1234567');
    expect(ok().disabled).toBe(true);
    await typePassword('12345678');
    expect(ok().disabled).toBe(false);
  });

  it('Redefinir fecha com senha e marca', async () => {
    const { fixture, el, ok, typePassword, close } = await setup();
    await typePassword('12345678');
    (el.querySelector('input[type=checkbox]') as HTMLInputElement).click();
    await fixture.whenStable();
    ok().click();
    expect(close).toHaveBeenCalledWith({ password: '12345678', mustChangePassword: true });
  });

  it('Cancelar fecha sem resultado', async () => {
    const { el, close } = await setup();
    (Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Cancelar') as HTMLButtonElement).click();
    expect(close).toHaveBeenCalledWith(undefined);
  });
});
