# Novidades após o login: design

## Intenção

Informar a equipe técnica do que mudou no Logs Monitor, com base nos commits, em um modal logo após o login. Quem marca
"Não exibir novamente" só volta a ver o modal quando houver novidades novas.

Decidido pelo usuário: público técnico, todos veem a mesma lista, texto reescrito e revisado, arquivo no repositório.
O restante é proposta, marcada como tal.

## Abordagens

- **Arquivo no repositório (escolhida pelo usuário).** Um comando gera o rascunho a partir dos commits; a revisão é feita
  no git. A lista sempre corresponde à versão publicada. Corrigir um texto exige nova publicação.
- **Tela de administração.** Corrige sem publicar, mas pede tela, tabelas e permissões, e a revisão se repete em cada
  instalação.
- **Texto no próprio commit.** Sem etapa separada, mas conflita com os commits curtos sem corpo e exige o `.git` no build
  Docker.

## Modal (proposta)

```
+--------------------------------------------------+
| Novidades                                        |
|                                                  |
| 25/12/2026                                       |
|  [Novo]      Busca nos combos de servidor,       |
|              arquivo e container                 |
|  [Novo]      Teclas de atalho; F1 mostra a lista |
|  [Correção]  Combos perdem o foco após a escolha |
|                                                  |
| [ ] Não exibir novamente até haver novidades     |
|                                         [Fechar] |
+--------------------------------------------------+
```

- Etiquetas: Novo, Melhoria e Correção. Publicação mais recente primeiro; a lista rola se for longa.
- Aparece só após um login, não ao recarregar a página. Com troca de senha obrigatória, aparece depois da troca.
- Mostra as publicações que o usuário ainda não dispensou, no máximo as 5 mais recentes.
- Fechar com a caixa marcada dispensa até a publicação mais recente exibida. Fechar sem marcar, inclusive com Esc, faz
  o modal voltar no próximo login.
- Sem novidades pendentes, ou com erro ao buscá-las, o modal não aparece e o uso do painel segue normal.
- Se falhar ao salvar a dispensa, o modal fecha e volta no próximo login.

## Arquivo e rascunho (proposta)

- `backend/src/main/resources/changelog.json`: lista de publicações com `id` sequencial, `date`, `lastCommit`, `draft` e
  `items` (`type` e `text`). Já entra no jar e na imagem, sem mudar o `Dockerfile`.
- `node scripts/novidades.mjs` lê os commits após o último `lastCommit`, sem merges, e acrescenta uma publicação com
  `draft: true`. O tipo é sugerido pelo prefixo e o texto inicial é o título do commit sem o prefixo.
- Commits `test`, `chore`, `build` e `docs` ficam fora. `refactor` entra como Melhoria, pois parte das mudanças
  visíveis foi registrada assim; a revisão remove o que não interessar.
- A revisão reescreve os textos, remove itens e tira o `draft`. Publicação em rascunho nunca é exibida.
- Já existindo rascunho, ou sem commits novos, o comando avisa e não altera o arquivo. Se o `lastCommit` não existir mais
  no histórico, avisa e aceita o commit inicial por parâmetro.
- Primeira publicação: mudanças visíveis de 24 e 25/12/2026, com textos revisados pelo usuário.

## API e banco (proposta)

- `GET /api/changelog`: publicações pendentes do usuário logado.
- `PUT /api/changelog/dismissed` com o `id`: registra a dispensa. Recusa `id` inexistente e nunca volta para um menor.
- Migração `V13`: coluna `changelog_dismissed_id integer` nula em `app_user`. Vale em qualquer navegador.
- Ambos exigem login e seguem as regras atuais de CSRF.

## Testes

Backend: pendências, dispensa, rascunho oculto, limite de 5 e acesso sem login. Frontend: exibição só após login, após a
troca de senha, caixa marcada e desmarcada, falha da API. Script: filtro de commits, tipos sugeridos e casos de aviso.

## Fora do escopo

Edição pelo painel, filtro por perfil, reabrir as novidades por um menu, publicação automática sem revisão e registro de
quem leu.

## A cargo de quem constrói

Nomes de classes e componentes, estilo das etiquetas (seguindo as tags existentes) e a organização interna do script.
