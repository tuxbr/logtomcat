import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { SEVERITY_LEVELS, SeverityLevel } from './log-format';

const SEVERITY_LABEL: Record<SeverityLevel, string> = {
  ERROR: 'ERROR',
  WARN: 'WARN',
  INFO: 'INFO',
};

/**
 * Faixa superior da tela do log: filtros rápidos por severidade (ERROR / WARN / INFO)
 * e navegação entre ocorrências (ir para número, Anterior / Próxima — Shift+F3 / F3).
 */
@Component({
  selector: 'app-log-toolbar',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="log-bar">
      <div class="sev-filters" role="group" aria-label="Filtrar por severidade">
        @for (lvl of severityLevels; track lvl) {
          <button
            type="button"
            class="sev-chip"
            [attr.data-level]="lvl"
            [class.on]="activeSeverities().has(lvl)"
            [attr.aria-pressed]="activeSeverities().has(lvl)"
            [disabled]="disabled()"
            (click)="toggleSeverity.emit(lvl)"
          >
            <span class="sev-dot" aria-hidden="true"></span>
            <span>{{ severityLabel[lvl] }}</span>
            <span class="sev-count">{{ counts()[lvl].toLocaleString('pt-BR') }}</span>
          </button>
        }
        @if (activeSeverities().size > 0) {
          <button type="button" class="sev-clear" [disabled]="disabled()" (click)="clearSeverities.emit()">
            Limpar
          </button>
        }
      </div>

      @if (showOccurrenceNav()) {
        <div class="occ-nav" role="group" aria-label="Navegar entre ocorrências">
          @if (occurrenceTotal() > 0) {
            <input
              #occInput
              type="text"
              inputmode="numeric"
              class="occ-input"
              [style.width.ch]="inputChars()"
              [value]="inputText()"
              placeholder="—"
              [disabled]="disabled()"
              aria-label="Ir para ocorrência"
              [title]="'Ir para ocorrência (1 a ' + occurrenceTotal().toLocaleString('pt-BR') + ')'"
              (focus)="occInput.select()"
              (keydown.enter)="commit(occInput, true)"
              (keydown.escape)="cancelInput($event, occInput)"
              (blur)="commit(occInput, false)"
            />
            <span class="occ-total" aria-live="polite">/ {{ occurrenceTotalLabel() }}</span>
          } @else {
            <span class="occ-count" aria-live="polite">{{ occurrenceTotalLabel() }}</span>
          }
          <button
            type="button"
            class="occ-btn"
            (click)="prev.emit()"
            [disabled]="disabled() || occurrenceTotal() === 0"
            aria-label="Ocorrência anterior"
            aria-keyshortcuts="Shift+F3"
            title="Anterior (Shift+F3)"
          >
            <svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
              <path d="M6 15l6-6 6 6" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </button>
          <button
            type="button"
            class="occ-btn"
            (click)="next.emit()"
            [disabled]="disabled() || occurrenceTotal() === 0"
            aria-label="Próxima ocorrência"
            aria-keyshortcuts="F3"
            title="Próxima (F3)"
          >
            <svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
              <path d="M6 9l6 6 6-6" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </button>
        </div>
      }
    </div>
  `,
  styles: `
    :host { display: block; flex: none; }

    .log-bar {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 8px 12px;
      min-height: 36px;
      padding: 5px 12px;
      background: #0b2029;
      border-bottom: 1px solid #0a1a22;
    }

    .sev-filters,
    .occ-nav {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 6px;
    }

    .sev-chip {
      --sev-color: #67c7d8;
      display: inline-flex;
      align-items: center;
      gap: 6px;
      height: 24px;
      padding: 0 8px;
      font: 600 0.72rem var(--lt-mono);
      color: var(--lt-screen-text);
      background: rgba(255, 255, 255, 0.04);
      border: 1px solid rgba(207, 221, 229, 0.16);
      border-radius: 999px;
      cursor: pointer;
      transition: background-color 120ms, border-color 120ms, color 120ms;

      &[data-level='ERROR'] { --sev-color: var(--lt-severe); }
      &[data-level='WARN'] { --sev-color: var(--lt-warning); }
      &[data-level='INFO'] { --sev-color: #67c7d8; }

      &:hover:not(:disabled) {
        background: rgba(255, 255, 255, 0.09);
        border-color: color-mix(in srgb, var(--sev-color) 55%, transparent);
      }

      &.on {
        color: #ffffff;
        background: color-mix(in srgb, var(--sev-color) 24%, transparent);
        border-color: var(--sev-color);
      }

      &:disabled { opacity: 0.45; cursor: default; }
      &:focus-visible { outline: 2px solid #3cc4cf; outline-offset: 1px; }
    }

    .sev-dot {
      width: 7px;
      height: 7px;
      border-radius: 50%;
      background: var(--sev-color);
    }

    .sev-count {
      padding: 0 5px;
      font-size: 0.7rem;
      font-weight: 600;
      color: var(--lt-screen-dim);
      background: rgba(0, 0, 0, 0.28);
      border-radius: 999px;
      font-variant-numeric: tabular-nums;
    }

    .sev-chip.on .sev-count {
      color: #ffffff;
      background: rgba(0, 0, 0, 0.35);
    }

    .sev-clear {
      height: 24px;
      padding: 0 8px;
      font: 500 0.74rem var(--lt-sans);
      color: var(--lt-screen-dim);
      background: transparent;
      border: 0;
      border-radius: 4px;
      cursor: pointer;

      &:hover:not(:disabled) { color: var(--lt-screen-text); background: var(--lt-petrol-2); }
      &:disabled { opacity: 0.45; cursor: default; }
      &:focus-visible { outline: 2px solid #3cc4cf; outline-offset: 1px; }
    }

    .occ-nav {
      margin-left: auto;
      gap: 4px;
    }

    .occ-input {
      box-sizing: content-box;
      height: 22px;
      padding: 0 5px;
      text-align: center;
      font: 600 0.75rem var(--lt-mono);
      font-variant-numeric: tabular-nums;
      color: #ffffff;
      background: rgba(255, 255, 255, 0.07);
      border: 1px solid rgba(207, 221, 229, 0.22);
      border-radius: 5px;

      &::placeholder { color: var(--lt-screen-dim); }
      &:hover:not(:disabled) { border-color: rgba(207, 221, 229, 0.4); }
      &:focus {
        outline: 2px solid #3cc4cf;
        outline-offset: 0;
        border-color: #3cc4cf;
        background: var(--lt-petrol-2);
      }
      &:disabled { opacity: 0.45; cursor: default; }
    }

    .occ-total,
    .occ-count {
      margin-right: 4px;
      font: 500 0.75rem var(--lt-mono);
      color: var(--lt-screen-dim);
      font-variant-numeric: tabular-nums;
    }

    .occ-btn {
      display: inline-grid;
      place-items: center;
      width: 26px;
      height: 24px;
      padding: 0;
      color: var(--lt-screen-text);
      background: rgba(255, 255, 255, 0.05);
      border: 1px solid rgba(207, 221, 229, 0.16);
      border-radius: 5px;
      cursor: pointer;
      transition: background-color 120ms, border-color 120ms;

      &:hover:not(:disabled) {
        background: var(--lt-petrol-2);
        border-color: rgba(207, 221, 229, 0.35);
      }

      &:disabled {
        color: var(--lt-screen-dim);
        opacity: 0.4;
        cursor: default;
      }

      &:focus-visible { outline: 2px solid #3cc4cf; outline-offset: 1px; }
    }

    @media (max-width: 900px) {
      .log-bar { padding: 6px 10px; gap: 6px 8px; }
      .occ-nav { margin-left: 0; }
    }
  `,
})
export class LogToolbarComponent {
  readonly counts = input.required<Record<SeverityLevel, number>>();
  readonly activeSeverities = input.required<ReadonlySet<SeverityLevel>>();
  readonly occurrencePos = input<number | null>(null);
  readonly occurrenceTotal = input.required<number>();
  readonly occurrenceTotalLabel = input.required<string>();
  readonly showOccurrenceNav = input(true);
  readonly disabled = input(false);

  readonly toggleSeverity = output<SeverityLevel>();
  readonly clearSeverities = output<void>();
  readonly prev = output<void>();
  readonly next = output<void>();
  readonly goTo = output<number>();

  protected readonly severityLevels = SEVERITY_LEVELS;
  protected readonly severityLabel = SEVERITY_LABEL;

  protected readonly inputText = computed(() => {
    const pos = this.occurrencePos();
    return pos === null ? '' : String(pos + 1);
  });

  protected readonly inputChars = computed(() => Math.max(3, String(this.occurrenceTotal()).length + 1));

  protected commit(inputEl: HTMLInputElement, fromEnter: boolean): void {
    const total = this.occurrenceTotal();
    if (total === 0) return;
    const raw = inputEl.value.trim();
    if (!raw) {
      inputEl.value = this.inputText();
      return;
    }
    if (!/^\d+$/.test(raw)) {
      inputEl.value = this.inputText();
      return;
    }
    const clamped = Math.min(Math.max(1, Number.parseInt(raw, 10)), total);
    inputEl.value = String(clamped);
    if (clamped - 1 !== this.occurrencePos() || fromEnter) {
      this.goTo.emit(clamped);
    }
    if (fromEnter) inputEl.select();
  }

  protected cancelInput(event: Event, inputEl: HTMLInputElement): void {
    event.preventDefault();
    inputEl.value = this.inputText();
    inputEl.blur();
  }
}
