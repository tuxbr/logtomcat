import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/** Marca do app: três linhas de log, a última terminando num cursor. */
@Component({
  selector: 'app-brand-mark',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <svg [attr.width]="size()" [attr.height]="size()" viewBox="0 0 24 24" aria-hidden="true">
      <rect x="2" y="4" width="15" height="3" rx="1.5" fill="currentColor" opacity="0.55" />
      <rect x="2" y="10.5" width="20" height="3" rx="1.5" fill="currentColor" opacity="0.8" />
      <rect x="2" y="17" width="9" height="3" rx="1.5" fill="currentColor" />
      <rect x="13" y="15.5" width="4" height="6" rx="1" fill="#3cc4cf" />
    </svg>
  `,
  styles: `:host { display: inline-flex; }`,
})
export class BrandMarkComponent {
  readonly size = input(22);
}
