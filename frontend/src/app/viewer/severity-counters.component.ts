import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { SEVERITY_LEVELS, SeverityLevel } from './log-format';

/** Contadores da faixa superior do log, por severidade (ERROR / WARN / INFO); selecionar um ou mais filtra o log por eles. */
@Component({
  selector: 'app-severity-counters',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="sev-counters" role="group" aria-label="Filtrar linhas por severidade">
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
          <span>{{ lvl }}</span>
          <span class="sev-count">{{ counts()[lvl].toLocaleString('pt-BR') }}</span>
        </button>
      }
      @if (activeSeverities().size > 0) {
        <button type="button" class="sev-clear" [disabled]="disabled()" (click)="clearSeverities.emit()">
          Limpar
        </button>
      }
    </div>
  `,
  styles: `
    :host { display: block; flex: none; }

    .sev-counters {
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
  `,
})
export class SeverityCountersComponent {
  readonly counts = input.required<Record<SeverityLevel, number>>();
  readonly activeSeverities = input.required<ReadonlySet<SeverityLevel>>();
  readonly disabled = input(false);

  readonly toggleSeverity = output<SeverityLevel>();
  readonly clearSeverities = output<void>();

  protected readonly severityLevels = SEVERITY_LEVELS;
}
