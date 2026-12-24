# Categoria do servidor: design

## Intenção

Mostrar a que ambiente cada servidor pertence (Produção, Homologação etc.) com uma tag pequena na barra lateral do
visualizador, e permitir filtrar a lista por essa categoria.

Pedido pelo usuário: tag de categoria ao lado do servidor, pequena, lista fixa, opção de filtrar.
O restante é proposta, marcada como tal.

## Abordagens

- **Lista fixa no sistema (escolhida pelo usuário).** Sem erro de digitação e com cor própria por categoria. Categoria
  nova exige alterar o código.
- **Cadastro de categorias.** Mais flexível, mas pede tela e tabela próprias para algo que raramente muda.
- **Texto livre.** Sem cadastro, mas "Produção" e "PROD" virariam categorias diferentes, o que quebraria o filtro.

## Categorias (proposta)

| Valor | Texto | Cor |
|---|---|---|
| `PRODUCAO` | Produção | vermelho claro |
| `HOMOLOGACAO` | Homologação | amarelo claro |
| `DESENVOLVIMENTO` | Desenvolvimento | azul claro |
| `TESTE` | Teste | cinza |

Cada servidor tem no máximo uma categoria, opcional. Os servidores atuais ficam sem categoria até serem editados.

## Barra lateral

- Tag de 10px na linha do nome, alinhada à direita (opção A da imagem; proposta, pois os nomes atuais são curtos).
  Nome longo é cortado com "…" e aparece inteiro no `title`; a tag nunca é cortada.
- Servidor sem categoria não mostra tag. O agrupamento Tomcat/Docker continua.

## Filtro

- Botão de funil ao lado da busca (escolhido pelo usuário no lugar da fileira de botões da primeira versão). Abre um
  menu com caixas de seleção, só com as categorias em uso e a quantidade de servidores de cada uma. Aparece quando há ao
  menos uma categoria em uso, mesmo que a busca esteja oculta (menos de 6 servidores).
- O botão fica colorido com filtro ligado, e o menu ganha "Limpar filtro". Marcar uma categoria não fecha o menu.
- Clicar liga ou desliga. Mais de uma ligada mostra servidores de qualquer uma delas; nenhuma ligada mostra todos.
- Combina com a busca por nome. Com filtro ligado, os grupos Tomcat/Docker aparecem abertos, como já ocorre na busca.
- Sem resultado: "Nenhum servidor encontrado."
- O servidor aberto continua aberto mesmo que o filtro o esconda da lista. A contagem "online" segue sendo do total.
- O filtro não fica salvo: ao recarregar a página, todos voltam a aparecer.
- Categoria ligada que deixa de existir na lista após atualizar é ignorada.
- Itens `menuitemcheckbox` com `aria-checked`, acionáveis pelo teclado.

## Administração e API

- Formulário do servidor: campo de seleção "Categoria", com "Sem categoria".
- Tabela de servidores: coluna "Categoria" com a mesma tag.
- Migração `V12`: coluna `category varchar(20)` nula em `server`.
- `category` em criar, editar e listar. Ausente ou nula na edição limpa a categoria.
- Leitores também recebem a categoria.

## Fora do escopo

Permissões por categoria, cadastro de categorias, filtro na tela de administração, tag no topo do visualizador.

## Testes

- Backend: criar, editar, limpar e listar categoria; valor inválido devolve 400; migração.
- Frontend: tag presente e ausente; filtro com uma, várias e nenhuma categoria; filtro com busca; grupos fechados
  abrindo com o filtro; formulário enviando e carregando a categoria.
