/** EventSource falso para testes: dispara eventos à mão. */
export class FakeEventSource {
  static instances: FakeEventSource[] = [];
  onerror: ((ev?: Event) => void) | null = null;
  closed = false;
  private listeners = new Map<string, ((ev: MessageEvent) => void)[]>();

  constructor(readonly url: string) {
    FakeEventSource.instances.push(this);
  }

  addEventListener(name: string, fn: (ev: MessageEvent) => void): void {
    this.listeners.set(name, [...(this.listeners.get(name) ?? []), fn]);
  }

  close(): void {
    this.closed = true;
  }

  emit(name: string, data: string): void {
    for (const fn of this.listeners.get(name) ?? []) fn({ data } as MessageEvent);
  }

  /** Evento SSE "error" enviado pelo servidor: o navegador o entrega em onerror como MessageEvent. */
  serverError(data: string): void {
    this.onerror?.({ type: 'error', data } as unknown as MessageEvent);
  }

  static get open(): FakeEventSource[] {
    return FakeEventSource.instances.filter((i) => !i.closed);
  }
}
