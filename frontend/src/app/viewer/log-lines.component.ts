import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  Injector,
  afterNextRender,
  effect,
  inject,
  input,
  output,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { CdkVirtualScrollViewport, ScrollingModule } from '@angular/cdk/scrolling';
import { highlight, levelClass } from './log-format';

/** Distância do fim (px) abaixo da qual consideramos que o usuário está "no fim". */
const BOTTOM_SLACK = 40;

/**
 * Lista de linhas de log com rolagem virtual.
 * `userScrolledUp` emite `true` quando o usuário sai do fim da lista e `false` quando volta a ele.
 */
@Component({
  selector: 'app-log-lines',
  imports: [ScrollingModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <cdk-virtual-scroll-viewport class="viewport" [itemSize]="20" minBufferPx="600" maxBufferPx="1200">
      <div *cdkVirtualFor="let line of lines(); let i = index; trackBy: trackByIndex" class="line" [class]="levelClass(line)">
        <span class="no" aria-hidden="true">{{ i + 1 }}</span>@for (seg of highlight(line, term(), regex()); track $index) {<span [class.hit]="seg.hit">{{ seg.text }}</span>}
      </div>
    </cdk-virtual-scroll-viewport>
  `,
  styles: `
    :host { display: block; height: 100%; min-height: 0; }
    .viewport {
      height: 100%;
      font-family: var(--lt-mono);
      font-size: 12.5px;
      font-variant-ligatures: none;
      color: var(--lt-screen-text);
      background: var(--lt-petrol);
      color-scheme: dark;
      /* a ancoragem de rolagem do navegador briga com o deslocamento da lista virtual e faz a barra pular sem parar */
      overflow-anchor: none;
      /* barra horizontal sempre presente: se ela surgisse depois da rolagem automática (linhas largas renderizadas),
         encolheria a área visível e esconderia a última linha */
      overflow-x: scroll;
    }
    .viewport ::selection { background: #2f6f85; }
    .line {
      height: 20px;
      line-height: 20px;
      white-space: pre;
      padding: 0 16px 0 0;
      border-left: 3px solid transparent;
    }
    .no {
      display: inline-block;
      width: 6ch;
      margin-right: 14px;
      text-align: right;
      color: #4f6a78;
      user-select: none;
    }
    @media (max-width: 900px) {
      .viewport { font-size: 11.5px; }
      .line { padding-left: 8px; }
      .no { display: none; }
    }
    .line:hover { background: var(--lt-petrol-2); }
    .sev { color: var(--lt-severe); border-left-color: var(--lt-severe); background: rgba(255, 123, 114, 0.07); }
    .warn { color: var(--lt-warning); border-left-color: var(--lt-warning); }
    .hit { background: var(--lt-hit); color: #1d1600; border-radius: 2px; }
  `,
})
export class LogLinesComponent {
  readonly lines = input.required<string[]>();
  readonly term = input('');
  readonly regex = input(false);
  readonly autoScroll = input(false);
  readonly userScrolledUp = output<boolean>();

  private readonly viewport = viewChild.required(CdkVirtualScrollViewport);
  private readonly destroyRef = inject(DestroyRef);
  private readonly injector = inject(Injector);
  private awayFromBottom = false;
  private lastTop = 0;
  private frame = 0;

  protected readonly levelClass = levelClass;
  protected readonly highlight = highlight;
  protected trackByIndex = (i: number) => i;

  constructor() {
    effect(() => {
      const count = this.lines().length;
      if (this.autoScroll() && count > 0) {
        // espera o viewport aplicar o novo conteúdo (altura total) antes de rolar
        afterNextRender(() => this.stickToEnd(), { injector: this.injector });
      }
    });
    afterNextRender(() => {
      this.viewport()
        .elementScrolled()
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe(() => this.onScroll());
    });
    this.destroyRef.onDestroy(() => cancelAnimationFrame(this.frame));
  }

  /** Rola até a última linha (usado pelo botão "Ir para o fim"). */
  scrollToEnd(): void {
    this.stickToEnd();
  }

  /** A altura da área mudou: a lista virtual só percebe sozinha quando a janela é redimensionada. */
  resized(): void {
    this.viewport().checkViewportSize();
    if (this.autoScroll()) this.stickToEnd();
  }

  /**
   * Rola até o fim e confere nos quadros seguintes: o viewport virtual pode ajustar a altura do conteúdo depois da
   * primeira rolagem (ex.: troca de arquivo), deixando a tela parada no meio.
   */
  private stickToEnd(tries = 10): void {
    cancelAnimationFrame(this.frame);
    this.frame = requestAnimationFrame(() => {
      const el = this.viewport().elementRef.nativeElement;
      el.scrollTop = el.scrollHeight;
      if (tries > 1) {
        this.frame = requestAnimationFrame(() => {
          if (this.autoScroll() && this.viewport().measureScrollOffset('bottom') > 1) this.stickToEnd(tries - 1);
        });
      }
    });
  }

  /**
   * Só considera que o usuário saiu do fim quando a posição sobe (rolagem dele); mudanças de altura do conteúdo ou a
   * própria rolagem automática não desligam o acompanhamento.
   */
  private onScroll(): void {
    const top = this.viewport().measureScrollOffset('top');
    const nearEnd = this.viewport().measureScrollOffset('bottom') <= BOTTOM_SLACK;
    const movedUp = top < this.lastTop;
    this.lastTop = top;
    const away = nearEnd ? false : movedUp ? true : this.awayFromBottom;
    if (away !== this.awayFromBottom) {
      this.awayFromBottom = away;
      this.userScrolledUp.emit(away);
    }
  }
}
