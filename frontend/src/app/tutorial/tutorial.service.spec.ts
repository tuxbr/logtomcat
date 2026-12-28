import { TestBed } from '@angular/core/testing';
import { ApplicationRef, provideZonelessChangeDetection } from '@angular/core';
import { Location } from '@angular/common';
import { SpyLocation, provideLocationMocks } from '@angular/common/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { OverlayContainer } from '@angular/cdk/overlay';
import { MatDialog } from '@angular/material/dialog';
import { TutorialService } from './tutorial.service';

const SEEN_URL = '/api/tutorial/seen';
const NOTE = 'Algumas opções só aparecem se o seu acesso permitir.';
const TITLES = [
  'Escolha o servidor e o arquivo',
  'Escolha como ler o log',
  'Encontre o que procura',
  'Baixe ou amplie o log',
  'Acompanhe mais de um log',
  'Ganhe tempo com os atalhos',
];

describe('TutorialService', () => {
  let service: TutorialService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        provideHttpClientTesting(),
        provideLocationMocks(),
      ],
    });
    service = TestBed.inject(TutorialService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(async () => {
    service.close();
    TestBed.inject(MatDialog).closeAll();
    await stable();
    http.match(() => true);
    TestBed.inject(OverlayContainer).ngOnDestroy();
  });

  const stable = () => TestBed.inject(ApplicationRef).whenStable();
  const modal = () => document.querySelector('mat-dialog-container') as HTMLElement | null;
  const heading = () => modal()!.querySelector('h2') as HTMLElement;
  const title = () => heading().textContent?.trim();
  const button = (text: string) =>
    Array.from(modal()!.querySelectorAll('button')).find((b) => b.textContent?.trim() === text);
  /** O modal só some do DOM depois da animação; espera isso acontecer. */
  const closed = () => vi.waitFor(() => expect(modal()).toBeNull());

  async function open(action: 'showFirst' | 'show') {
    service[action]();
    await stable();
  }

  async function click(text: string, times = 1) {
    for (let i = 0; i < times; i++) {
      button(text)!.click();
      await stable();
    }
  }

  it('percorre os 6 passos', async () => {
    await open('show');
    for (let i = 0; i < TITLES.length; i++) {
      expect(title()).toBe(TITLES[i]);
      expect(modal()!.textContent).toContain(`${i + 1} de 6`);
      expect(button('Voltar') !== undefined).toBe(i > 0);
      if (i < TITLES.length - 1) await click('Próximo');
    }
  });

  it('passo 2 mostra o modo como combo, com as três opções', async () => {
    await open('show');
    await click('Próximo');
    expect(modal()!.querySelector('.art .combo small')?.textContent).toBe('Modo');
    const options = Array.from(modal()!.querySelectorAll('.art .options > *')).map((o) => o.textContent?.trim());
    expect(options).toEqual(['Ao vivo', 'Últimas linhas', 'Filtro']);
  });

  it('"Voltar" retorna ao passo anterior', async () => {
    await open('show');
    await click('Próximo');
    await click('Voltar');
    expect(title()).toBe(TITLES[0]);
  });

  it('último passo troca os botões', async () => {
    await open('show');
    expect(button('Pular')).toBeDefined();
    expect(button('Concluir')).toBeUndefined();
    await click('Próximo', 5);
    expect(button('Concluir')).toBeDefined();
    expect(button('Próximo')).toBeUndefined();
    expect(button('Pular')).toBeUndefined();
  });

  it('nota de permissão só nos passos 2 a 4', async () => {
    await open('show');
    const withNote: number[] = [];
    for (let i = 1; i <= 6; i++) {
      if (modal()!.textContent!.includes(NOTE)) withNote.push(i);
      if (i < 6) await click('Próximo');
    }
    expect(withNote).toEqual([2, 3, 4]);
  });

  it('foco vai para o título ao trocar de passo', async () => {
    await open('show');
    button('Próximo')!.focus();
    await click('Próximo');
    expect(document.activeElement).toBe(heading());
  });

  const waysToClose: [string, () => Promise<void>][] = [
    [
      'Concluir',
      async () => {
        await click('Próximo', 5);
        await click('Concluir');
      },
    ],
    ['Pular', () => click('Pular')],
    [
      'Esc',
      async () => {
        const esc = new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true });
        Object.defineProperty(esc, 'keyCode', { value: 27 });
        document.body.dispatchEvent(esc);
      },
    ],
    ['clique fora', async () => (document.querySelector('.cdk-overlay-backdrop') as HTMLElement).click()],
  ];

  it.each(waysToClose)('showFirst grava uma vez ao fechar: %s', async (_, leave) => {
    await open('showFirst');
    await leave();
    await closed();
    const req = http.expectOne(SEEN_URL);
    expect(req.request.method).toBe('PUT');
    req.flush(null);
  });

  it('Voltar do navegador não fecha nem grava', async () => {
    await open('showFirst');
    await click('Próximo');
    (TestBed.inject(Location) as SpyLocation).simulateUrlPop('/login');
    await stable();
    http.expectNone(SEEN_URL);
    expect(title()).toBe(TITLES[1]);
  });

  it('close não grava', async () => {
    await open('showFirst');
    service.close();
    await closed();
    http.expectNone(SEEN_URL);
  });

  it('show não grava', async () => {
    await open('show');
    await click('Pular');
    await closed();
    http.expectNone(SEEN_URL);
  });

  it('reabrir começa no passo 1', async () => {
    await open('show');
    await click('Próximo');
    await click('Pular');
    await closed();
    await open('show');
    expect(title()).toBe(TITLES[0]);
    expect(modal()!.textContent).toContain('1 de 6');
  });

  it('falha ao gravar é silenciosa', async () => {
    await open('showFirst');
    await click('Pular');
    await closed();
    http.expectOne(SEEN_URL).flush(null, { status: 500, statusText: 'erro' });
    await stable();
    expect(modal()).toBeNull();
    expect(document.querySelector('[role=alert]')).toBeNull();
  });
});
