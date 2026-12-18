import { Injectable, InjectionToken, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../core/api.service';

export type LiveEvent =
  | { type: 'lines'; lines: string[] }
  | { type: 'reset' }
  | { type: 'rotated'; file: string }
  | { type: 'down' };

export const EVENT_SOURCE_FACTORY = new InjectionToken<(url: string) => EventSource>('EVENT_SOURCE_FACTORY', {
  providedIn: 'root',
  factory: () => (url: string) => new EventSource(url),
});

/** Envolve o SSE do backend num Observable; cancelar a inscrição fecha a conexão. */
@Injectable({ providedIn: 'root' })
export class LiveStreamService {
  private readonly api = inject(ApiService);
  private readonly factory = inject(EVENT_SOURCE_FACTORY);

  connect(serverId: number, file: string): Observable<LiveEvent> {
    return new Observable<LiveEvent>((subscriber) => {
      const es = this.factory(this.api.streamUrl(serverId, file));
      const listen = (name: string, map: (data: unknown) => LiveEvent | null) =>
        es.addEventListener(name, (ev) => {
          let data: unknown;
          try {
            data = JSON.parse((ev as MessageEvent<string>).data);
          } catch {
            return; // evento malformado é ignorado
          }
          const out = map(data);
          if (out) subscriber.next(out);
        });

      listen('lines', (d) =>
        Array.isArray(d) && d.every((x) => typeof x === 'string') ? { type: 'lines', lines: d as string[] } : null,
      );
      listen('reset', () => ({ type: 'reset' }));
      listen('rotated', (d) => {
        const f = (d as { file?: unknown } | null)?.file;
        return typeof f === 'string' ? { type: 'rotated', file: f } : null;
      });
      es.onerror = () => {
        es.close(); // sem reconexão automática do navegador
        subscriber.next({ type: 'down' });
        subscriber.complete();
      };
      return () => es.close();
    });
  }
}
