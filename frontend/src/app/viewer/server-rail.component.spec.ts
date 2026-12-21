import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { ServerSummary } from '../core/models';
import { ServerRailComponent } from './server-rail.component';

const srv = (id: number, name: string, extra: Partial<ServerSummary> = {}): ServerSummary => ({
  id,
  name,
  baseUrl: 'http://x',
  type: 'TOMCAT',
  tomcatVersion: '10',
  status: 'ONLINE',
  actions: ['VIEW'],
  ...extra,
});

describe('ServerRailComponent', () => {
  async function setup(servers: ServerSummary[], selectedId: number | null = null) {
    TestBed.configureTestingModule({ imports: [ServerRailComponent], providers: [provideZonelessChangeDetection()] });
    const fixture = TestBed.createComponent(ServerRailComponent);
    fixture.componentRef.setInput('servers', servers);
    fixture.componentRef.setInput('selectedId', selectedId);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    const names = () => Array.from(el.querySelectorAll('.srv-name')).map((n) => n.textContent?.trim());
    return { fixture, el, names };
  }

  it('conta os online e marca o selecionado', async () => {
    const { el } = await setup([srv(1, 'a'), srv(2, 'b', { status: 'OFFLINE' })], 2);
    expect(el.querySelector('.rail-count')?.textContent).toContain('1/2 online');
    expect(el.querySelector('.srv.selected .srv-name')?.textContent).toBe('b');
  });

  it('agrupa por tipo só quando há Tomcat e Docker', async () => {
    const { fixture, el } = await setup([srv(1, 'a'), srv(2, 'b')]);
    expect(el.querySelectorAll('.rail-group').length).toBe(0);
    fixture.componentRef.setInput('servers', [srv(1, 'a'), srv(2, 'dk', { type: 'DOCKER', tomcatVersion: undefined })]);
    await fixture.whenStable();
    expect(Array.from(el.querySelectorAll('.rail-group')).map((g) => g.textContent?.trim())).toEqual(['Tomcat', 'Docker']);
  });

  it('busca aparece a partir de 6 servidores e filtra pelo nome', async () => {
    const few = await setup([srv(1, 'a')]);
    expect(few.el.querySelector('.rail-search')).toBeNull();
    TestBed.resetTestingModule();

    const { fixture, el, names } = await setup(
      ['app01', 'app02', 'Batch', 'db', 'web', 'APP03'].map((n, i) => srv(i + 1, n)),
    );
    const input = el.querySelector('.rail-search') as HTMLInputElement;
    input.value = 'app';
    input.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    expect(names()).toEqual(['app01', 'app02', 'APP03']);

    input.value = 'zzz';
    input.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    expect(el.querySelector('.rail-none')?.textContent).toContain('Nenhum servidor encontrado.');
  });

  it('lista vazia mostra a mensagem recebida', async () => {
    const { fixture, el } = await setup([]);
    fixture.componentRef.setInput('emptyMessage', 'Nenhum servidor cadastrado.');
    await fixture.whenStable();
    expect(el.querySelector('.rail-empty')?.textContent).toContain('Nenhum servidor cadastrado.');
  });

  it('clique emite o id escolhido', async () => {
    const { fixture, el } = await setup([srv(1, 'a'), srv(7, 'b')]);
    const picked: number[] = [];
    fixture.componentInstance.picked.subscribe((id) => picked.push(id));
    (el.querySelectorAll('.srv')[1] as HTMLButtonElement).click();
    expect(picked).toEqual([7]);
  });

  it('botão de atualizar emite reload e fica desabilitado enquanto carrega', async () => {
    const { fixture, el } = await setup([srv(1, 'a')]);
    let reloads = 0;
    fixture.componentInstance.reload.subscribe(() => reloads++);
    const btn = el.querySelector('.rail-reload') as HTMLButtonElement;
    btn.click();
    expect(reloads).toBe(1);
    fixture.componentRef.setInput('loading', true);
    await fixture.whenStable();
    expect(btn.disabled).toBe(true);
    expect(btn.classList).toContain('spinning');
  });

  it('classe open acompanha a entrada', async () => {
    const { fixture, el } = await setup([srv(1, 'a')]);
    expect(el.classList.contains('open')).toBe(false);
    fixture.componentRef.setInput('open', true);
    await fixture.whenStable();
    expect(el.classList.contains('open')).toBe(true);
  });
});
