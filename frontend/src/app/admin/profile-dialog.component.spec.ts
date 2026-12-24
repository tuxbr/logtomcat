import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { Profile } from '../core/models';
import { ProfileDialogComponent } from './profile-dialog.component';

type C = ProfileDialogComponent & Record<string, any>;

const ADMIN_PROFILE: Profile = {
  id: 1,
  name: 'Administrador',
  description: 'Acesso total',
  system: true,
  userCount: 1,
  active: true,
};

const SUPPORT_PROFILE: Profile = {
  id: 2,
  name: 'Suporte',
  description: null,
  system: false,
  userCount: 3,
  active: true,
};

describe('ProfileDialogComponent', () => {
  let http: HttpTestingController;

  async function setup(profile: Profile | null = null) {
    const close = vi.fn();
    TestBed.configureTestingModule({
      imports: [ProfileDialogComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: MAT_DIALOG_DATA, useValue: { profile } },
        { provide: MatDialogRef, useValue: { close } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(ProfileDialogComponent);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    const saveBtn = () =>
      Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Salvar') as HTMLButtonElement;
    const cancelBtn = () =>
      Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Cancelar') as HTMLButtonElement;
    return { fixture, c: fixture.componentInstance as C, el, saveBtn, cancelBtn, close };
  }

  afterEach(() => http.verify());

  it('cria perfil e fecha o modal com o resultado', async () => {
    const { fixture, c, el, saveBtn, close } = await setup(null);
    expect(el.querySelector('h2')?.textContent?.trim()).toBe('Novo perfil');
    expect(saveBtn().disabled).toBe(true);

    c['name'].set(' Dev ');
    await fixture.whenStable();
    expect(saveBtn().disabled).toBe(false);

    saveBtn().click();
    const req = http.expectOne('/api/profiles');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ name: 'Dev' });
    const created: Profile = { id: 3, name: 'Dev', description: null, system: false, userCount: 0, active: true };
    req.flush(created, { status: 201, statusText: 'Created' });
    await fixture.whenStable();
    expect(close).toHaveBeenCalledWith(created);
  });

  it('edita perfil de sistema com nome travado', async () => {
    const { fixture, el, saveBtn, close } = await setup(ADMIN_PROFILE);
    expect(el.querySelector('h2')?.textContent?.trim()).toBe('Editar perfil');
    const nameInput = el.querySelector('input') as HTMLInputElement;
    expect(nameInput.disabled).toBe(true);
    expect(nameInput.value).toBe('Administrador');

    saveBtn().click();
    const req = http.expectOne('/api/profiles/1');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({ name: 'Administrador', description: 'Acesso total' });
    req.flush(ADMIN_PROFILE);
    await fixture.whenStable();
    expect(close).toHaveBeenCalledWith(ADMIN_PROFILE);
  });

  it('edita perfil comum permitindo alterar nome e descrição', async () => {
    const { fixture, c, el, saveBtn, close } = await setup(SUPPORT_PROFILE);
    const nameInput = el.querySelector('input') as HTMLInputElement;
    expect(nameInput.disabled).toBe(false);

    c['name'].set('Suporte N2');
    c['description'].set('Atendimento avançado');
    await fixture.whenStable();
    saveBtn().click();
    const req = http.expectOne('/api/profiles/2');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({ name: 'Suporte N2', description: 'Atendimento avançado' });
    const updated: Profile = { ...SUPPORT_PROFILE, name: 'Suporte N2', description: 'Atendimento avançado' };
    req.flush(updated);
    await fixture.whenStable();
    expect(close).toHaveBeenCalledWith(updated);
  });

  it('mostra erro de nome repetido sem fechar o modal', async () => {
    const { fixture, c, el, close } = await setup(null);
    c['name'].set('Suporte');
    c['save']();
    http.expectOne('/api/profiles').flush({ error: 'PROFILE_NAME_TAKEN' }, { status: 409, statusText: 'Conflict' });
    await fixture.whenStable();
    expect(el.textContent).toContain('Já existe um perfil com esse nome.');
    expect(close).not.toHaveBeenCalled();
  });

  it('Cancelar fecha sem resultado e sem chamar a API', async () => {
    const { cancelBtn, close } = await setup(null);
    cancelBtn().click();
    expect(close).toHaveBeenCalledWith(undefined);
    http.expectNone('/api/profiles');
  });
});
