# Modo escuro

**Objetivo:** permitir que o usuário ative e desative o modo escuro por um ícone na barra superior, com a escolha lembrada após o logout.

## Decisões

- Ícone ao lado do menu do usuário: lua no modo claro, sol no escuro.
- Sem escolha salva, o painel abre no modo claro.
- A área do log não muda: já é escura.
- Login e troca de senha seguem a última escolha, sem o ícone.
- Só o frontend muda.

## Abordagens

- **Guardar no navegador (escolhida):** `localStorage`, como o menu lateral recolhido. Vale já na tela de login; não acompanha o usuário em outro navegador e é compartilhada por quem usa o mesmo.
- **Guardar na conta:** acompanharia o usuário, mas exige banco e backend, e o login não saberia o tema.

## Como funciona

- `ThemeService` guarda a escolha em `lt.theme` e marca `data-theme="dark"` no `<html>`.
- Um script no `index.html` aplica a marca antes da primeira pintura, para não piscar em branco.
- `data-theme="dark"` só troca o `color-scheme`. Cada cor é declarada uma vez, com `light-dark(claro, escuro)`, em `styles.scss`.

## Testes

Botão alterna, atualiza o rótulo e salva; a escolha salva é aplicada ao abrir e sobrevive ao logout.
