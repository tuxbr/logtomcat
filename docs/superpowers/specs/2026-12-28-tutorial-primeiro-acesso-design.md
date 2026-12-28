# Tutorial no primeiro acesso: design

## Intenção

Apresentar as principais funcionalidades no primeiro acesso, para que a pessoa consiga consultar logs sozinha (objetivo
inferido, não corrigido pelo usuário).

Decidido pelo usuário: tutorial no primeiro acesso, só sobre a consulta de logs, igual para todos, em janela com passos.
O restante é proposta.

## Abordagens

- **Janela com passos (escolhida pelo usuário).** Funciona com a tela vazia, sem servidor liberado e no celular. Mostra
  desenhos dos controles, não os controles reais.
- **Balões sobre a tela real.** Ensina melhor onde cada coisa está, mas para no primeiro passo sem servidor liberado ou
  com ele offline, e pode quebrar quando a tela mudar.
- **Dicas avulsas.** Interrompem menos, mas não dão visão geral e exigem guardar cada dica vista.

## Passos

| # | Título | Texto | Ilustração |
|---|---|---|---|
| 1 | Escolha o servidor e o arquivo | Digite para buscar o servidor e depois o arquivo ou container. O ponto verde indica que o servidor está online. Se a lista estiver vazia, peça ao administrador para incluir você em um grupo. | Campos Servidor e Arquivo |
| 2 | Escolha como ler o log | No campo Modo, Ao vivo mostra as linhas conforme chegam, e você pode pausar. Últimas linhas mostra o que já passou. | Campo Modo com as três opções |
| 3 | Encontre o que procura | O modo Filtro busca por texto e por período. O botão .* ativa expressão regular. Clique em um nível, como ERROR, para colorir as linhas dele. F3 vai para a próxima ocorrência. | Campos Texto, De, Até, Filtrar e nível ERROR |
| 4 | Baixe ou amplie o log | Baixar salva o arquivo inteiro. O botão no canto inferior direito expande a área do log; Esc restaura. | Botões Baixar e Expandir |
| 5 | Acompanhe mais de um log | Abra outro log em uma nova aba, no botão +. Lado a lado mostra dois logs ao mesmo tempo. | Aba, botão + e Lado a lado |
| 6 | Ganhe tempo com os atalhos | F1 mostra as teclas de atalho. Para rever este tutorial, abra o menu do usuário, no topo à direita. | Teclas Alt+S, Alt+A, Alt+M e F1 |

Os passos 2 a 4 trazem a nota "Algumas opções só aparecem se o seu acesso permitir."

## Comportamento

- Abre após o login de quem ainda não viu. Com troca de senha obrigatória, abre depois da troca. Recarregar a página não
  abre.
- Botões Pular, Voltar e Próximo; no último passo, Concluir no lugar de Próximo e sem Pular. Mostra "2 de 6".
- Concluir, Pular, Esc ou clicar fora contam como visto, e o tutorial não abre mais sozinho. Sair do painel ou recarregar
  com a janela aberta não conta.
- Quem já usa o painel também vê uma vez.
- No login em que o tutorial abre, as Novidades não abrem; ficam para o login seguinte.
- Item "Tutorial" no menu do usuário, antes de "Novidades", para todos e em qualquer tela. Rever não grava nada.
- Se falhar ao gravar, o tutorial volta no próximo login, sem mensagem de erro.
- Ao trocar de passo, o foco e o leitor de tela acompanham o novo título. As ilustrações são decorativas.

## API e banco

- Migração `V15`: coluna `tutorial_seen boolean not null default false` em `app_user`. Vale em qualquer navegador.
- `POST /api/auth/login` e `GET /api/auth/me` passam a trazer `tutorialSeen`.
- `PUT /api/tutorial/seen`: marca o usuário logado. Repetir não causa erro. Exige login e segue as regras atuais de CSRF.

## Testes

Backend: usuário novo e existente começam sem ter visto; marcar altera só o próprio usuário; acesso sem login é recusado.
Frontend: abre só após login e só para quem não viu; Novidades não abrem junto e abrem para quem já viu; navegação entre
passos; cada forma de fechar grava; sair do painel não grava; abertura pelo menu não grava; falha ao gravar.

## Fora do escopo

Telas de administração, textos por perfil, edição pelo painel, reexibição automática quando o tutorial mudar e relatório
de quem viu.

## A cargo de quem constrói

Nomes de classes, desenho das ilustrações (em HTML e CSS, com as cores do painel, sem capturas de tela) e organização
interna. Usa o Angular Material já presente, sem biblioteca nova.
