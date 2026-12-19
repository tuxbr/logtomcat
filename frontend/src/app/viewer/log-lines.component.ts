import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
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
      <div *cdkVirtualFor="let line of lines(); trackBy: trackByIndex" class="line" [class]="levelClass(line)">
        @for (seg of highlight(line, term(), regex()); track $index) {<span [class.hit]="seg.hit">{{ seg.text }}</span>}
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
    }
    .viewport ::selection { background: #2f6f85; }
    .line {
      height: 20px;
      line-height: 20px;
      white-space: pre;
      padding: 0 16px 0 14px;
      border-left: 3px solid transparent;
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
  private awayFromBottom = false;

  protected readonly levelClass = levelClass;
  protected readonly highlight = highlight;
  protected trackByIndex = (i: number) => i;

  constructor() {
    effect(() => {
      const count = this.lines().length;
      if (this.autoScroll() && count > 0) {
        const vp = this.viewport();
        // espera o viewport medir o novo conteúdo antes de rolar
        requestAnimationFrame(() => vp.scrollToIndex(count - 1));
      }
    });
    afterNextRender(() => {
      this.viewport()
        .elementScrolled()
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe(() => {
          const away = this.viewport().measureScrollOffset('bottom') > BOTTOM_SLACK;
          if (away !== this.awayFromBottom) {
            this.awayFromBottom = away;
            this.userScrolledUp.emit(away);
          }
        });
    });
  }

  /** Rola até a última linha (usado pelo botão "Ir para o fim"). */
  scrollToEnd(): void {
    const count = this.lines().length;
    if (count > 0) this.viewport().scrollToIndex(count - 1);
  }
}
