import { InjectionToken } from '@angular/core';

/** Confirmação simples (window.confirm), injetável para testes. */
export const CONFIRM = new InjectionToken<(message: string) => boolean>('CONFIRM', {
  providedIn: 'root',
  factory: () => (message: string) => window.confirm(message),
});

/** Entrada simples de texto (window.prompt), injetável para testes. */
export const PROMPT = new InjectionToken<(message: string) => string | null>('PROMPT', {
  providedIn: 'root',
  factory: () => (message: string) => window.prompt(message),
});
