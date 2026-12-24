import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { MatDialog } from '@angular/material/dialog';
import { of } from 'rxjs';
import { CONFIRM } from '../core/dialogs';
import { Profile } from '../core/models';
import { ProfileDialogComponent } from './profile-dialog.component';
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
  let dialogResult: Profile | undefined;
  let dialogOpen: ReturnType<typeof vi.fn>;

  async function setup(profiles: Profile[] = PROFILES) {
    confirmAnswer = true;
    confirmSpy.mockClear();
    dialogResult = undefined;
    dialogOpen = vi.fn(() => ({ afterClosed: () => of(dialogResult) }));
    TestBed.configureTestingModule({
      imports: [ProfilesComponent],
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: CONFIRM, useValue: confirmSpy },
        { provide: MatDialog, useValue: { open: dialogOpen } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(ProfilesComponent);
    fixture.detectChanges();
    http.expectOne('/api/profiles').flush(profiles);
    await fixture.whenStable();
    return { fixture, c: fixture.componentInstance as C, el: fixture.nativeElement as HTMLElement };
  }

  afterEach(() => http.verify());

  it('lista perfis com contagem, marca Sistema e placeholder para descrição vazia', async () => {
    const { el } = await setup();
    const rows = el.querySelectorAll('tr.mat-mdc-row');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('Sistema');
    expect(rows[1].textContent).not.toContain('Sistema');
    const cells = Array.from(rows[1].querySelectorAll('td')).map((td) => td.textContent?.trim());
    expect(cells).toContain('Suporte');
    expect(cells[1]).toBe('—');
    expect(cells).toContain('3');
  });

  it('abre o modal de novo perfil ao clicar no botão e recarrega ao salvar', async () => {
    const { fixture, el } = await setup();
    const created: Profile = { id: 3, name: 'Dev', description: null, system: false, userCount: 0, active: true };
    dialogResult = created;

    (el.querySelector('header.page-head button') as HTMLButtonElement).click();
    expect(dialogOpen).toHaveBeenCalledWith(ProfileDialogComponent, {
      data: { profile: null },
    });

    http.expectOne('/api/profiles').flush([...PROFILES, created]);
    await fixture.whenStable();
    expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(3);
  });

  it('cancelar o modal não recarrega os perfis', async () => {
    const { fixture, el } = await setup();
    dialogResult = undefined;

    (el.querySelector('header.page-head button') as HTMLButtonElement).click();
    await fixture.whenStable();
    http.expectNone('/api/profiles');
  });

  it('Administrador não tem Excluir e Editar abre o modal com o perfil', async () => {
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

    dialogResult = PROFILES[0];
    c['startEdit'](PROFILES[0]);
    expect(dialogOpen).toHaveBeenCalledWith(ProfileDialogComponent, {
      data: { profile: PROFILES[0] },
    });
    http.expectOne('/api/profiles').flush(PROFILES);
    await fixture.whenStable();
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

  describe('filtros', () => {
    const MIXED: Profile[] = [
      { id: 1, name: 'Administrador', description: 'Acesso total', system: true, userCount: 1, active: true },
      { id: 2, name: 'Operação', description: null, system: false, userCount: 3, active: true },
      { id: 3, name: 'Legado', description: 'Antigo', system: false, userCount: 0, active: false },
    ];

    it('filtra por nome ignorando maiúsculas e acentos', async () => {
      const { fixture, el } = await setup(MIXED);
      const input = el.querySelector('.filters input[type=search]') as HTMLInputElement;
      const type = async (value: string) => {
        input.value = value;
        input.dispatchEvent(new Event('input'));
        await fixture.whenStable();
      };

      await type('operacao');
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(1);
      expect(el.querySelector('tr.mat-mdc-row')?.textContent).toContain('Operação');

      await type('LEGADO');
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(1);
      expect(el.querySelector('tr.mat-mdc-row')?.textContent).toContain('Legado');
    });

    it('filtra por situação (Ativo / Inativo / Todas)', async () => {
      const { fixture, c, el } = await setup(MIXED);
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(3);

      c['statusFilter'].set('ACTIVE');
      await fixture.whenStable();
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(2);
      expect(el.textContent).not.toContain('Legado');

      c['statusFilter'].set('INACTIVE');
      await fixture.whenStable();
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(1);
      expect(el.querySelector('tr.mat-mdc-row')?.textContent).toContain('Legado');

      c['statusFilter'].set('ALL');
      await fixture.whenStable();
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(3);
    });

    it('combina nome e situação, mostra vazio e limpa os filtros', async () => {
      const { fixture, c, el } = await setup(MIXED);
      expect(el.querySelector('.filters button')).toBeNull();

      c['search'].set('legado');
      c['statusFilter'].set('ACTIVE');
      await fixture.whenStable();
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(0);
      expect(el.querySelector('.empty')?.textContent?.trim()).toBe('Nenhum perfil encontrado.');

      const clearBtn = el.querySelector('.filters button') as HTMLButtonElement;
      expect(clearBtn.textContent?.trim()).toBe('Limpar');
      clearBtn.click();
      await fixture.whenStable();
      expect(c['search']()).toBe('');
      expect(c['statusFilter']()).toBe('ALL');
      expect(el.querySelectorAll('tr.mat-mdc-row').length).toBe(3);
      expect(el.querySelector('.empty')).toBeNull();
      expect(el.querySelector('.filters button')).toBeNull();
    });
  });
});
