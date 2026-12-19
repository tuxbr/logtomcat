import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { EVENT_SOURCE_FACTORY, LiveEvent, LiveStreamService } from './live-stream.service';
import { FakeEventSource } from './fake-event-source';

describe('LiveStreamService', () => {
  let service: LiveStreamService;

  beforeEach(() => {
    FakeEventSource.instances = [];
    TestBed.configureTestingModule({
      providers: [
        provideZonelessChangeDetection(),
        provideHttpClient(),
        { provide: EVENT_SOURCE_FACTORY, useValue: (url: string) => new FakeEventSource(url) },
      ],
    });
    service = TestBed.inject(LiveStreamService);
  });

  it('emite lines/reset/rotated a partir dos eventos SSE', () => {
    const got: LiveEvent[] = [];
    service.connect(1, 'catalina.out').subscribe((e) => got.push(e));
    const es = FakeEventSource.instances[0];
    expect(es.url).toBe('/api/servers/1/files/catalina.out/stream');
    es.emit('lines', JSON.stringify(['a', 'b']));
    es.emit('reset', '{}');
    es.emit('rotated', JSON.stringify({ file: 'catalina.2026-12-19.log' }));
    expect(got).toEqual([
      { type: 'lines', lines: ['a', 'b'] },
      { type: 'reset' },
      { type: 'rotated', file: 'catalina.2026-12-19.log' },
    ]);
  });

  it('ignora JSON malformado', () => {
    const got: LiveEvent[] = [];
    service.connect(1, 'f').subscribe((e) => got.push(e));
    FakeEventSource.instances[0].emit('lines', '{nao-json');
    expect(got).toEqual([]);
  });

  it('unsubscribe fecha o EventSource', () => {
    const sub = service.connect(1, 'f').subscribe();
    expect(FakeEventSource.instances[0].closed).toBe(false);
    sub.unsubscribe();
    expect(FakeEventSource.instances[0].closed).toBe(true);
  });

  it('onerror emite down, fecha e completa', () => {
    const got: LiveEvent[] = [];
    let done = false;
    service.connect(1, 'f').subscribe({ next: (e) => got.push(e), complete: () => (done = true) });
    const es = FakeEventSource.instances[0];
    es.onerror?.();
    expect(got).toEqual([{ type: 'down' }]);
    expect(es.closed).toBe(true);
    expect(done).toBe(true);
  });

  it('evento "error" do servidor emite down com o código, fecha e completa', () => {
    const got: LiveEvent[] = [];
    let done = false;
    service.connect(1, 'f').subscribe({ next: (e) => got.push(e), complete: () => (done = true) });
    const es = FakeEventSource.instances[0];
    es.serverError('{"error":"TOO_MANY_STREAMS"}');
    expect(got).toEqual([{ type: 'down', reason: 'TOO_MANY_STREAMS' }]);
    expect(es.closed).toBe(true); // sem a reconexão automática do EventSource
    expect(done).toBe(true);
  });

  it('evento "error" com data inválida vira down sem código', () => {
    const got: LiveEvent[] = [];
    service.connect(1, 'f').subscribe((e) => got.push(e));
    FakeEventSource.instances[0].serverError('nao-json');
    expect(got).toEqual([{ type: 'down' }]);
    expect(got[0]).not.toHaveProperty('reason');
  });
});
