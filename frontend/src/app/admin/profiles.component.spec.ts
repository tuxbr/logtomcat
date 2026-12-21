import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { CONFIRM } from '../core/dialogs';
import { Profile } from '../core/models';
import { ProfilesComponent } from './profiles.component';

type C = ProfilesComponent & Record<string, any>;

const PROFILES: Profile[] = [
  { id: 1, name: 'Administrador', description: 'Acesso total', system: true, userCount: 1, active: true },
  { id: 2, name: 'Suporte', description: null, system: false, userCount: 3, active: true },
];

describe('ProfilesComponent', () => {
  let http: HttpTestingController;
  let confirmAnswer: boolean;
  const confirmSpy = vi.fn((_: string) => confirmAnswer);

  async function setup() {
    confirmAnswer = true;
    confirmSpy.mockClear();
    TestBed.configureTestingModule({
      imports: [ProfilesComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: CONFIRM, useValue: confirmSpy },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(ProfilesComponent);
    fixture.detectChanges();
    http.expectOne('/api/profiles').flush(PROFILES);
    await fixture.whenStable();
    return { fixture, c: fixture.componentInstance as C, el: fixture.nativeElement as HTMLElement };
  }

  afterEach(() => http.verify());

  it('lista perfis com contagem e marca Sistema', async () => {
    const { el } = await setup();
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('Sistema');
    expect(rows[1].textContent).not.toContain('Sistema');
    const cells = Array.from(rows[1].querySelectorAll('td')).map((td) => td.textContent?.trim());
    expect(cells).toContain('Suporte');
    expect(cells).toContain('3');
  });

  it('cria perfil', async () => {
    const { fixture, c } = await setup();
    c['startNew']();
    c['name'].set('Dev');
    expect(c['canSave']()).toBe(true);
    c['save']();
    const req = http.expectOne('/api/profiles');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ name: 'Dev' });
    req.flush(PROFILES[1], { status: 201, statusText: 'Created' });
    http.expectOne('/api/profiles').flush(PROFILES);
    await fixture.whenStable();
    expect(c['editing']()).toBe(false);
  });

  it('Administrador não tem Excluir e nome fica desabilitado', async () => {
    const { fixture, c, el } = await setup();
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    const labels = async (r: Element) => {
      (r.querySelector('button.more') as HTMLButtonElement).click();
      await fixture.whenStable();
      const items = Array.from(document.querySelectorAll('.mat-mdc-menu-panel [mat-menu-item]')).map((b) =>
        b.textContent?.trim(),
      );
      (document.querySelector('.cdk-overlay-backdrop') as HTMLElement).click();
      await fixture.whenStable();
      return items;
    };
    expect(await labels(rows[0])).toEqual(['Editar']);
    expect(await labels(rows[1])).toEqual(['Editar', 'Desativar', 'Excluir']);

    c['startEdit'](PROFILES[0]);
    await fixture.whenStable();
    const name = el.querySelector('mat-card input') as HTMLInputElement;
    expect(name.disabled).toBe(true);

    c['save']();
    const req = http.expectOne('/api/profiles/1');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({ name: 'Administrador', description: 'Acesso total' });
    req.flush(PROFILES[0]);
    http.expectOne('/api/profiles').flush(PROFILES);
    await fixture.whenStable();
  });

  it('mostra erro de nome repetido', async () => {
    const { fixture, c, el } = await setup();
    c['startNew']();
    c['name'].set('Suporte');
    c['save']();
    http.expectOne('/api/profiles').flush({ error: 'PROFILE_NAME_TAKEN' }, { status: 409, statusText: 'Conflict' });
    await fixture.whenStable();
    expect(el.textContent).toContain('Já existe um perfil com esse nome.');
  });

  it('excluir pede confirmação com contagem', async () => {
    const { fixture, c } = await setup();
    confirmAnswer = false;
    c['remove'](PROFILES[1]);
    expect(confirmSpy).toHaveBeenCalledWith('Excluir o perfil Suporte? 3 usuário(s) perderão os acessos dados por ele.');
    http.expectNone('/api/profiles/2');

    confirmAnswer = true;
    c['remove'](PROFILES[1]);
    const req = http.expectOne('/api/profiles/2');
    expect(req.request.method).toBe('DELETE');
    req.flush(null, { status: 204, statusText: 'No Content' });
    http.expectOne('/api/profiles').flush([PROFILES[0]]);
    await fixture.whenStable();
    expect(c['profiles']().length).toBe(1);
  });

  it('desativa e reativa perfil sem confirmação e mostra a situação', async () => {
    const { fixture, c, el } = await setup();
    expect(el.querySelectorAll('tr.mat-mdc-row')[1].textContent).toContain('Ativo');
    c['toggleActive'](PROFILES[1]);
    expect(confirmSpy).not.toHaveBeenCalled();
    const off = http.expectOne('/api/profiles/2/active');
    expect(off.request.method).toBe('PUT');
    expect(off.request.body).toEqual({ active: false });
    const inativo = { ...PROFILES[1], active: false };
    off.flush(inativo);
    http.expectOne('/api/profiles').flush([PROFILES[0], inativo]);
    await fixture.whenStable();
    const row = el.querySelectorAll('tr.mat-mdc-row')[1];
    expect(row.textContent).toContain('Inativo');
    expect(row.classList).toContain('inativo');

    c['toggleActive'](inativo);
    const on = http.expectOne('/api/profiles/2/active');
    expect(on.request.body).toEqual({ active: true });
    on.flush(PROFILES[1]);
    http.expectOne('/api/profiles').flush(PROFILES);
    await fixture.whenStable();
  });
});
