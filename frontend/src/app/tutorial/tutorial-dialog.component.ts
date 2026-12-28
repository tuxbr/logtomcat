import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialogModule } from '@angular/material/dialog';

interface TutorialStep {
  title: string;
  text: string;
  /** Mostra o aviso de que as opções dependem do acesso liberado. */
  note: boolean;
}

/** A ilustração de cada passo fica no template, pela posição nesta lista. */
const STEPS: TutorialStep[] = [
  {
    title: 'Escolha o servidor e o arquivo',
    text: 'Digite para buscar o servidor e depois o arquivo ou container. O ponto verde indica que o servidor está online. Se a lista estiver vazia, peça ao administrador para incluir você em um grupo.',
    note: false,
  },
  {
    title: 'Escolha como ler o log',
    text: 'No campo Modo, Ao vivo mostra as linhas conforme chegam, e você pode pausar. Últimas linhas mostra o que já passou.',
    note: true,
  },
  {
    title: 'Encontre o que procura',
    text: 'O modo Filtro busca por texto e por período. O botão .* ativa expressão regular. Clique em um nível, como ERROR, para colorir as linhas dele. F3 vai para a próxima ocorrência.',
    note: true,
  },
  {
    title: 'Baixe ou amplie o log',
    text: 'Baixar salva o arquivo inteiro. O botão no canto inferior direito expande a área do log; Esc restaura.',
    note: true,
  },
  {
    title: 'Acompanhe mais de um log',
    text: 'Abra outro log em uma nova aba, no botão +. Lado a lado mostra dois logs ao mesmo tempo.',
    note: false,
  },
  {
    title: 'Ganhe tempo com os atalhos',
    text: 'F1 mostra as teclas de atalho. Para rever este tutorial, abra o menu do usuário, no topo à direita.',
    note: false,
  },
];

/** Tutorial da consulta de logs, um passo por vez. */
@Component({
  selector: 'app-tutorial-dialog',
  imports: [MatDialogModule, MatButtonModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title #heading tabindex="-1">{{ step().title }}</h2>
    <mat-dialog-content>
      <div class="art" aria-hidden="true">
        @switch (index()) {
          @case (0) {
            <span class="field combo"><small>Servidor</small><span><i class="dot"></i>tomcat-a</span><svg class="arrow" viewBox="0 0 24 24" width="18" height="18"><path d="M7 10l5 5 5-5z" /></svg></span>
            <span class="field combo"><small>Arquivo</small><span>catalina.out</span><svg class="arrow" viewBox="0 0 24 24" width="18" height="18"><path d="M7 10l5 5 5-5z" /></svg></span>
          }
          @case (1) {
            <span class="field combo"><small>Modo</small><span>Ao vivo</span><svg class="arrow" viewBox="0 0 24 24" width="18" height="18"><path d="M7 10l5 5 5-5z" /></svg></span>
            <span class="options"><b>Ao vivo</b><span>Últimas linhas</span><span>Filtro</span></span>
          }
          @case (2) {
            <span class="field"><small>Texto</small><span>timeout <code>.*</code></span></span>
            <span class="field"><small>De</small><span>08:00</span></span>
            <span class="field"><small>Até</small><span>09:30</span></span>
            <span class="btn primary">Filtrar</span>
            <span class="level">ERROR</span>
          }
          @case (3) {
            <span class="captioned">
              <span class="btn"><svg viewBox="0 0 24 24" width="18" height="18"><path d="M12 4v11m0 0l-4.5-4.5M12 15l4.5-4.5M5 20h14" /></svg></span>
              Baixar
            </span>
            <span class="captioned">
              <span class="btn"><svg viewBox="0 0 24 24" width="18" height="18"><path d="M12 10V3M9 6l3-3 3 3M12 14v7M9 18l3 3 3-3" /></svg></span>
              Expandir
            </span>
          }
          @case (4) {
            <span class="tab">tomcat-a › catalina.out</span>
            <span class="btn">+</span>
            <span class="btn">
              <svg viewBox="0 0 24 24" width="18" height="18"><rect x="3" y="4" width="18" height="16" rx="2" /><path d="M12 4v16" /></svg>
              Lado a lado
            </span>
          }
          @case (5) {
            <kbd>Alt+S</kbd><kbd>Alt+A</kbd><kbd>Alt+M</kbd><kbd>F1</kbd>
          }
        }
      </div>
      <p>{{ step().text }}</p>
      @if (step().note) {
        <p class="note">Algumas opções só aparecem se o seu acesso permitir.</p>
      }
    </mat-dialog-content>
    <mat-dialog-actions>
      @if (!last()) {
        <button mat-button type="button" mat-dialog-close>Pular</button>
      }
      <span class="count">{{ index() + 1 }} de {{ total }}</span>
      @if (index() > 0) {
        <button mat-button type="button" (click)="go(-1)">Voltar</button>
      }
      @if (last()) {
        <button mat-flat-button type="button" mat-dialog-close>Concluir</button>
      } @else {
        <button mat-flat-button type="button" (click)="go(1)">Próximo</button>
      }
    </mat-dialog-actions>
  `,
  styles: `
    h2:focus { outline: none; }

    /* altura fixa: os botões não mudam de lugar entre os passos */
    mat-dialog-content { min-height: 260px; box-sizing: border-box; }
    @media (max-width: 599px) {
      /* título em uma linha e texto mais longo sem mudar a altura */
      :host { --mat-dialog-subhead-size: 1.25rem; }
      mat-dialog-content { min-height: 326px; }
    }

    .art {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: center;
      gap: 10px;
      min-height: 128px;
      box-sizing: border-box;
      margin-bottom: 16px;
      padding: 16px;
      font-size: 0.88rem;
      color: var(--lt-ink);
      background: var(--lt-concrete);
      border-radius: 8px;
    }

    .field, .btn, .options, kbd {
      background: var(--lt-field);
      border: 1px solid var(--lt-line);
      border-radius: 6px;
    }

    .field {
      display: grid;
      gap: 2px;
      padding: 6px 12px;
      small { color: var(--lt-ink-soft); }
    }

    .combo {
      grid-template-columns: 1fr auto;
      align-items: center;
      column-gap: 14px;
      small { grid-column: 1; }
      .arrow { grid-area: 1 / 2 / 3 / 3; margin-right: -4px; color: var(--lt-ink-soft); }
    }

    .dot {
      display: inline-block;
      width: 8px;
      height: 8px;
      margin-right: 8px;
      border-radius: 50%;
      background: var(--lt-online);
    }

    code { margin-left: 8px; font-family: var(--lt-mono); color: var(--lt-signal); }

    .options {
      display: grid;
      overflow: hidden;
      > * { padding: 5px 14px; }
      b { font-weight: 600; background: var(--lt-active); }
    }

    .btn { display: inline-flex; align-items: center; gap: 6px; padding: 8px 14px; }
    .btn.primary { color: #ffffff; background: var(--lt-signal-fill); border-color: var(--lt-signal-fill); }
    /* fundo do log nos dois temas, como na tela */
    .level {
      padding: 5px 12px;
      font: 600 0.8rem var(--lt-mono);
      color: var(--lt-severe);
      background: var(--lt-petrol);
      border: 1px solid var(--lt-severe);
      border-radius: 999px;
    }

    .tab {
      padding: 8px 14px;
      font-weight: 600;
      background: var(--lt-field);
      border: 1px solid var(--lt-line);
      border-top: 3px solid var(--lt-signal);
      border-radius: 6px 6px 0 0;
    }

    .captioned { display: grid; justify-items: center; gap: 6px; width: 84px; }

    svg path, svg rect {
      fill: none;
      stroke: currentColor;
      stroke-width: 2;
      stroke-linecap: round;
      stroke-linejoin: round;
    }

    .arrow path { fill: currentColor; stroke: none; }

    kbd { padding: 4px 10px; font: 600 0.85rem var(--lt-mono); border-bottom-width: 2px; }

    p { margin: 0; color: var(--lt-ink); }
    .note { margin-top: 8px; font-size: 0.85rem; color: var(--lt-ink-soft); }
    .count { margin: 0 auto 0 8px; font-size: 0.85rem; color: var(--lt-ink-soft); }
  `,
})
export class TutorialDialogComponent {
  private readonly injector = inject(Injector);
  private readonly heading = viewChild.required<ElementRef<HTMLElement>>('heading');

  protected readonly total = STEPS.length;
  protected readonly index = signal(0);
  protected readonly step = computed(() => STEPS[this.index()]);
  protected readonly last = computed(() => this.index() === STEPS.length - 1);

  /** Muda de passo e leva o foco ao novo título, para o leitor de tela anunciá-lo. */
  protected go(delta: 1 | -1): void {
    this.index.update((i) => i + delta);
    afterNextRender(() => this.heading().nativeElement.focus(), { injector: this.injector });
  }
}
