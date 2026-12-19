import { Injectable, InjectionToken, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../core/api.service';

export type LiveEvent =
  | { type: 'lines'; lines: string[] }
  | { type: 'reset' }
  | { type: 'rotated'; file: string }
  /** Conexão encerrada; reason é o código do evento SSE "error" do backend (ex.: BUSY), quando houver. */
  | { type: 'down'; reason?: string };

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
      // Recebe tanto a queda da conexão (Event) quanto o evento SSE "error" do backend (MessageEvent com data),
      // enviado quando o stream não pode começar. Fecha nos dois casos: sem reconexão automática do navegador.
      es.onerror = (ev?: Event) => {
        es.close();
        const reason = errorCode(ev);
        subscriber.next(reason ? { type: 'down', reason } : { type: 'down' });
        subscriber.complete();
      };
      return () => es.close();
    });
  }
}

function errorCode(ev: Event | undefined): string | undefined {
  const data = (ev as MessageEvent | undefined)?.data;
  if (typeof data !== 'string') return undefined;
  try {
    const code = (JSON.parse(data) as { error?: unknown } | null)?.error;
    return typeof code === 'string' ? code : undefined;
  } catch {
    return undefined;
  }
}
