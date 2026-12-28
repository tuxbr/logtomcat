import { Injectable, signal } from '@angular/core';

/** Mesma chave lida pelo script do index.html, que aplica o tema antes da primeira pintura. */
const THEME_KEY = 'lt.theme';

/** Tema do painel. A escolha fica no navegador e, por isso, continua valendo depois do logout. */
@Injectable({ providedIn: 'root' })
export class ThemeService {
  readonly dark = signal(localStorage.getItem(THEME_KEY) === 'dark');

  constructor() {
    this.apply();
  }

  toggle(): void {
    this.dark.update((v) => !v);
    localStorage.setItem(THEME_KEY, this.name());
    this.apply();
  }

  private name(): 'dark' | 'light' {
    return this.dark() ? 'dark' : 'light';
  }

  private apply(): void {
    document.documentElement.dataset['theme'] = this.name();
  }
}
