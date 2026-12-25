# Versão do app na tela

**Objetivo:** mostrar no painel uma versão `1.0.N` que sobe sozinha a cada publicação com código novo.

## Abordagens

1. **Arquivo no frontend, comitado pelo script (escolhida).** Os três lugares ficam no frontend; não mexe em backend, segurança nem Dockerfile. Custa um commit automático por versão.
2. Arquivo no backend com API: serviria a outros sistemas, mas exige rota pública por causa do login.
3. Tags do git: sem commit, mas esquecer de enviá-las permite repetir número em outra máquina.

## Comportamento

- `scripts/versao.mjs` roda nos dois `.bat`, depois das novidades e antes do `docker build`. Erro interrompe o build.
- Soma 1 se o conteúdo comitado de `backend`, `frontend`, `docker` ou `Dockerfile` mudou desde o último commit de `frontend/src/app/core/version.ts`. `frontend/README.md` não conta: não entra na imagem.
- Publicar o mesmo código no outro destino mantém o número.
- Mudança só em agentes ou documentação não conta. Se ela gerar novidades, `changelog.json` muda e a versão sobe.
- Comita só o arquivo da versão, como `chore: versão 1.0.N`. O push continua manual.
- Alterações não comitadas não sobem o número: o script avisa e segue. No próprio `version.ts`, é erro.
- O arquivo nasce com `1.0.0`, que significa "nunca publicado"; a primeira publicação é sempre `1.0.1`.
- Texto "Versão 1.0.N" no cartão de login (abaixo do botão), fixo no rodapé do menu lateral e ao lado do título de Novidades.

## Fora do escopo

Versão dos agentes, tag da imagem Docker e incremento das partes maior e menor.
