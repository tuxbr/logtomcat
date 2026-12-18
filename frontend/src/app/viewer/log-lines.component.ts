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
    <cdk-virtual-scroll-viewport class="viewport" [itemSize]="18" minBufferPx="600" maxBufferPx="1200">
      <div *cdkVirtualFor="let line of lines(); trackBy: trackByIndex" class="line" [class]="levelClass(line)">
        @for (seg of highlight(line, term(), regex()); track $index) {<span [class.hit]="seg.hit">{{ seg.text }}</span>}
      </div>
    </cdk-virtual-scroll-viewport>
  `,
  styles: `
    :host { display: block; height: 100%; min-height: 0; }
    .viewport {
      height: 100%;
      font-family: ui-monospace, Consolas, 'Courier New', monospace;
      font-size: 12.5px;
      background: var(--mat-sys-surface-container-lowest);
      border: 1px solid var(--mat-sys-outline-variant);
    }
    .line { height: 18px; line-height: 18px; white-space: pre; padding: 0 8px; }
    .sev { color: #b3261e; }
    .warn { color: #8a6100; }
    .hit { background: #ffe082; }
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
