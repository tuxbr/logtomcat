import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { AppUserRow, Profile } from '../core/models';
import { CreateUserDialogComponent } from './create-user-dialog.component';

type C = CreateUserDialogComponent & Record<string, any>;

const PROFILES: Profile[] = [
  { id: 1, name: 'Administrador', description: null, system: true, userCount: 1, active: true },
  { id: 2, name: 'Dev', description: null, system: false, userCount: 1, active: true },
];

describe('CreateUserDialogComponent', () => {
  let http: HttpTestingController;

  async function setup(profiles: Profile[] = PROFILES) {
    const close = vi.fn();
    TestBed.configureTestingModule({
      imports: [CreateUserDialogComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: MAT_DIALOG_DATA, useValue: { profiles } },
        { provide: MatDialogRef, useValue: { close } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(CreateUserDialogComponent);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    const submitBtn = () =>
      Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Criar usuário') as HTMLButtonElement;
    const cancelBtn = () =>
      Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Cancelar') as HTMLButtonElement;
    return { fixture, c: fixture.componentInstance as C, el, submitBtn, cancelBtn, close };
  }

  afterEach(() => http.verify());

  it('mostra Login antes de Nome no formulário', async () => {
    const { el } = await setup();
    const labels = Array.from(el.querySelectorAll('mat-label')).map((l) => l.textContent?.trim());
    expect(labels.slice(0, 2)).toEqual(['Login', 'Nome']);
  });

  it('login é obrigatório para criar', async () => {
    const { c } = await setup();
    c['fullName'].set('João');
    c['password'].set('12345678');
    expect(c['canCreate']()).toBe(false);
    c['username'].set('joao');
    expect(c['canCreate']()).toBe(true);
  });

  it('nome é obrigatório para criar', async () => {
    const { c } = await setup();
    c['username'].set('joao');
    c['password'].set('12345678');
    c['fullName'].set('  ');
    expect(c['canCreate']()).toBe(false);
    c['fullName'].set('João');
    expect(c['canCreate']()).toBe(true);
  });

  it('cria usuário sem perfis e senha mínima de 8', async () => {
    const { fixture, c, submitBtn, close } = await setup();
    c['fullName'].set(' João Silva ');
    c['username'].set('joao');
    c['password'].set('1234567');
    await fixture.whenStable();
    expect(c['canCreate']()).toBe(false);
    expect(submitBtn().disabled).toBe(true);

    c['password'].set('12345678');
    await fixture.whenStable();
    expect(c['canCreate']()).toBe(true);
    expect(submitBtn().disabled).toBe(false);

    submitBtn().click();
    const req = http.expectOne('/api/users');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({
      username: 'joao',
      fullName: 'João Silva',
      password: '12345678',
      profileIds: [],
      mustChangePassword: false,
    });
    const created: AppUserRow = {
      id: 3,
      username: 'joao',
      fullName: 'João Silva',
      profiles: [],
      admin: false,
      active: true,
      initialAdmin: false,
      mustChangePassword: false,
    };
    req.flush(created);
    await fixture.whenStable();
    expect(close).toHaveBeenCalledWith(created);
  });

  it('cria usuário com perfis', async () => {
    const { fixture, c, close } = await setup();
    c['fullName'].set(' João Silva ');
    c['username'].set('joao');
    c['password'].set('12345678');
    c['profileIds'].set([1, 2]);
    c['create']();
    const req = http.expectOne('/api/users');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({
      username: 'joao',
      fullName: 'João Silva',
      password: '12345678',
      profileIds: [1, 2],
      mustChangePassword: false,
    });
    const created: AppUserRow = {
      id: 3,
      username: 'joao',
      fullName: 'João Silva',
      profiles: [{ id: 1, name: 'Administrador' }, { id: 2, name: 'Dev' }],
      admin: true,
      active: true,
      initialAdmin: false,
      mustChangePassword: false,
    };
    req.flush(created);
    await fixture.whenStable();
    expect(close).toHaveBeenCalledWith(created);
  });

  it('cria usuário com o checkbox marcado envia true', async () => {
    const { fixture, c, close } = await setup();
    c['fullName'].set(' João Silva ');
    c['username'].set('joao');
    c['password'].set('12345678');
    c['mustChange'].set(true);
    c['create']();
    const req = http.expectOne('/api/users');
    expect(req.request.body.mustChangePassword).toBe(true);
    const created: AppUserRow = {
      id: 3,
      username: 'joao',
      fullName: 'João Silva',
      profiles: [],
      admin: false,
      active: true,
      initialAdmin: false,
      mustChangePassword: true,
    };
    req.flush(created);
    await fixture.whenStable();
    expect(close).toHaveBeenCalledWith(created);
  });

  it('mostra erro 409 como "Usuário já existe" sem fechar o modal', async () => {
    const { fixture, c, el, close } = await setup();
    c['fullName'].set('Ana');
    c['username'].set('ana');
    c['password'].set('12345678');
    c['create']();
    http.expectOne('/api/users').flush({ error: 'USERNAME_TAKEN' }, { status: 409, statusText: 'Conflict' });
    await fixture.whenStable();
    expect(el.textContent).toContain('Usuário já existe');
    expect(close).not.toHaveBeenCalled();
  });

  it('oferece os perfis recebidos no seletor', async () => {
    const { fixture, el } = await setup();
    (el.querySelector('mat-select .mat-mdc-select-trigger') as HTMLElement).click();
    await fixture.whenStable();
    const panels = document.querySelectorAll('.mat-mdc-select-panel');
    const names = Array.from(panels[panels.length - 1].querySelectorAll('mat-option')).map((o) =>
      o.textContent?.trim(),
    );
    (document.querySelector('.cdk-overlay-backdrop') as HTMLElement).click();
    await fixture.whenStable();
    expect(names).toEqual(['Administrador', 'Dev']);
  });

  it('Cancelar fecha sem resultado e sem chamar a API', async () => {
    const { cancelBtn, close } = await setup();
    cancelBtn().click();
    expect(close).toHaveBeenCalledWith(undefined);
    http.expectNone('/api/users');
  });
});
