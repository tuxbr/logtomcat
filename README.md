# Logs Monitor

Painel web para consultar os logs `catalina.*` de vários Tomcats em um só lugar: lista de arquivos, últimas linhas, busca (texto, regex, data), acompanhamento ao vivo, download e auditoria de acessos.

## Arquitetura

```
 Navegador (Angular 21)
        |  HTTPS, sessão + CSRF
        v
 Backend central (Spring Boot 4, Java 25)  --- banco: H2 em arquivo (padrão) ou PostgreSQL
        |  HTTP + Bearer token (por servidor, guardado cifrado)
        +--> logagent (war no Tomcat A)  --> $CATALINA_BASE/logs/catalina.*
        +--> logagent (war no Tomcat B)  --> ...
        +--> logagent-docker (container no host Docker)  --> logs dos containers liberados
```

- `frontend/`: SPA Angular. No build, é empacotada dentro do jar do backend (`static/`), então há um único artefato.
- `backend/`: API, autenticação, cadastro de servidores, proxy dos logs e auditoria.
- `agent/`: aplicação web (.war) instalada em cada Tomcat, somente leitura. Veja [agent/README.md](agent/README.md).
- `docker-agent/`: agente (`logagent-docker`) que roda como container em cada host Docker e lê só o log dos containers liberados, também somente leitura. Veja [docker-agent/README.md](docker-agent/README.md).

Requisitos: o **backend precisa de Java 25**; o **agente roda em Java 8 ou superior** (Tomcat 9 ou 10.x). Os requisitos do agente Docker estão em [docker-agent/README.md](docker-agent/README.md).

> Aviso: com o Tomcat parado, o log não fica disponível no painel. O agente roda dentro do Tomcat, então o servidor aparece como OFFLINE (em até 30 s) e os arquivos só voltam a ser lidos quando o Tomcat subir novamente.

## Como rodar o backend

Variáveis de ambiente:

| Variável | Descrição |
|---|---|
| `LOGSMONITOR_SECRET_KEY` | Obrigatória. 32 bytes em base64, usada para cifrar os tokens dos agentes. Gere com `openssl rand -base64 32`. Guarde-a: trocá-la invalida os tokens já cadastrados. |
| `LOGSMONITOR_ADMIN_USER` | Usuário admin criado na primeira subida, quando não há nenhum usuário. |
| `LOGSMONITOR_ADMIN_PASSWORD` | Senha desse admin. |
| `SPRING_PROFILES_ACTIVE=postgres` | Opcional. Usa PostgreSQL em vez do H2. Exige `DB_URL` (ex.: `jdbc:postgresql://host:5432/logtomcat`), `DB_USER` e `DB_PASSWORD`. |

Sem o perfil `postgres`, o banco é um H2 em arquivo em `./data/logtomcat`.

Os nomes antigos `LOGTOMCAT_SECRET_KEY`, `LOGTOMCAT_ADMIN_USER` e `LOGTOMCAT_ADMIN_PASSWORD` ainda são aceitos quando o nome novo não está definido. Nos arquivos `docker-compose*.yml` só valem os nomes novos.

```sh
export LOGSMONITOR_SECRET_KEY=$(openssl rand -base64 32)
export LOGSMONITOR_ADMIN_USER=admin
export LOGSMONITOR_ADMIN_PASSWORD='troque-esta-senha'

cd backend
./mvnw verify                   # compila o frontend (npm ci + ng build) e gera target/logtomcat-1.0.0.jar
java -jar target/logtomcat-1.0.0.jar   # exige Java 25
```

Acesse `http://localhost:8080`. Para pular o build do Angular (por exemplo, no desenvolvimento do backend): `./mvnw verify -Dfrontend.skip=true`.

**JDK e Maven.** O `mvnw` (no Windows, `mvnw.cmd`) baixa e usa o Maven 3.9.11, então não é preciso ter o Maven instalado. O próprio Maven precisa rodar no **Java 25**: o plugin do Spring Boot 4 roda dentro dele e não funciona em JDKs antigos. Por isso, o `JAVA_HOME` precisa apontar para um JDK 25 quando você rodar o `mvnw`. Se a máquina usa outro JDK como padrão, defina-o só para este projeto:

- **Terminal do VS Code:** use `terminal.integrated.env.windows` (com `JAVA_HOME` e o `bin` do JDK no início do `PATH`) em `.vscode/settings.json`.
- **Claude Code:** use `"env": { "JAVA_HOME": "..." }` em `.claude/settings.local.json`.

Os dois arquivos são locais e ficam fora do git.

Desenvolvimento do frontend: `cd frontend && npm start` (proxy de `/api` para `localhost:8080`, veja `frontend/proxy.conf.json`).

## Docker

Uma única imagem (`Dockerfile` na raiz) com build em três estágios: Node 22 compila o Angular, Maven + JDK 25 gera o jar e o runtime é `eclipse-temurin:25-jre`, executando como usuário não root.

```sh
docker build -t logtomcat .

docker run -d --name logtomcat -p 8080:8080 \
  -e LOGSMONITOR_SECRET_KEY="$(openssl rand -base64 32)" \
  -e LOGSMONITOR_ADMIN_USER=admin \
  -e LOGSMONITOR_ADMIN_PASSWORD='troque-esta-senha' \
  -v logtomcat-data:/app/data \
  logtomcat
```

- **Volume**: `/app/data` guarda o banco H2. Sem o volume, os dados se perdem ao recriar o container. Use sempre a mesma `LOGSMONITOR_SECRET_KEY` com o mesmo volume.
- **PostgreSQL**: adicione `-e SPRING_PROFILES_ACTIVE=postgres -e DB_URL=... -e DB_USER=... -e DB_PASSWORD=...`.
- **Healthcheck**: `GET /api/health` (sem login, retorna `{"status":"UP"}`), usado pelo `HEALTHCHECK` da imagem.
- **Docker Compose**: `docker-compose.yml` traz a aplicação com volume nomeado e um serviço `postgres` comentado. Defina `LOGSMONITOR_SECRET_KEY` e `LOGSMONITOR_ADMIN_PASSWORD` no ambiente ou em um `.env` e rode `docker compose up -d --build`.
- **Parada do container**: ao receber o SIGTERM, o backend fecha na hora as conexões abertas com os agentes (streams ao vivo e downloads), então o desligamento termina em poucos segundos (medido: cerca de 1,4 s com um stream aberto, saída 143) com o `docker stop` padrão. Como rede de segurança, `spring.lifecycle.timeout-per-shutdown-phase` é de 5 s, abaixo dos 10 s do Docker; clientes SSE reconectam sozinhos. O compose ainda define `stop_grace_period: 20s` por folga.
- **Rede com proxy TLS** (antivírus/proxy corporativo que intercepta HTTPS): coloque o certificado raiz (`.crt` ou `.cer`) em `docker/extra-certs/`; ele é importado nos estágios de build (Node e Maven), não vai para a imagem final nem para o git.

## Publicando novidades

Após o login, o painel mostra as mudanças de `backend/src/main/resources/changelog.json`. **A lista é gerada sozinha**: `5.build_logsmonitor.bat` e `0.build_aws_logsmonitor.bat` rodam `node scripts/novidades.mjs --publicar` antes do `docker build`. O comando acrescenta os commits feitos desde a última publicação e comita só esse arquivo. Depois do build, envie o commit com `git push`.

- O texto exibido é o título do commit, sem o prefixo: `feat` vira Novo, `fix` vira Correção e os demais viram Melhoria. `test`, `chore`, `build` e `docs` ficam de fora; use esses tipos no que não interessa a quem usa o painel.
- As novidades são agrupadas pela versão em que saíram (campo `version`). As anteriores à 1.0.1 não têm versão e aparecem só com a data.
- A data exibida é a do dia em que a versão **entrou no ar**: o painel a grava no banco na primeira vez que sobe com aquela novidade, e reiniciar não a altera. Cada ambiente tem a sua. O campo `date` do arquivo é só o dia em que a lista foi gerada.
- Sem commits novos, nada muda e o build segue. Em caso de erro, o build para antes de gerar a imagem.
- Para corrigir um texto, edite o arquivo, valide com `./mvnw test -Dfrontend.skip=true -Dtest=ChangelogCatalogTest` (em `backend/`) e faça o commit como `docs:`. Um arquivo inválido deixa o painel sem novidades.
- Para revisar antes de publicar, rode `node scripts/novidades.mjs` sem `--publicar`: ele cria um rascunho, que só aparece no painel depois que a linha `"draft": true` for removida. O build para enquanto houver rascunho.
- Se o histórico foi refeito (rebase ou squash) e o último commit publicado não for encontrado, informe o commit inicial: `node scripts/novidades.mjs --publicar <commit>`.

## Versão do painel

O painel mostra a versão `1.0.N` na tela de login, no rodapé do menu lateral e na janela de Novidades. **Ela sobe sozinha**: os mesmos `.bat` rodam `node scripts/versao.mjs` antes do `docker build`, que soma 1 e comita `frontend/src/app/core/version.ts`. Depois do build, envie o commit com `git push`.

- O número só sobe se houver commit novo em `backend`, `frontend`, `docker` ou `Dockerfile`. Publicar o mesmo código no registro local e na AWS mantém a versão.
- Alterações não comitadas entram na imagem, mas não mudam a versão; o script avisa.
- Em caso de erro, o build para antes de gerar a imagem.

## Cadastrando servidores

1. Instale o agente em cada Tomcat e defina o `auth.token` (veja [agent/README.md](agent/README.md)).
2. No painel, como admin, abra "Servidores" e cadastre a URL base do agente (ex.: `http://tomcat-a:8080/logagent`) e o token.
3. Use "Testar conexão" para validar. O token é guardado cifrado com `LOGSMONITOR_SECRET_KEY`.

Opcionalmente, escolha a **Categoria** do servidor (Produção, Homologação, Desenvolvimento ou Teste). Ela aparece como tag na lista de servidores e serve de filtro; não altera permissões.

Restrinja o acesso ao agente por IP (somente o backend) conforme descrito em [agent/README.md](agent/README.md).

## Containers Docker

Além dos Tomcats, o painel mostra o log de aplicações que rodam em containers Docker (por exemplo, uma API Spring Boot), na mesma tela e com as mesmas regras: grupos, ações (Ver, Buscar, Ao vivo, Baixar), auditoria e encerramento de streams. Quem só precisa ler log não ganha acesso ao Portainer nem ao host.

O acesso ao Docker é feito pelo **agente Docker** (`docker-agent/`), que fica no host, lê apenas os containers listados na configuração dele e não executa nenhuma ação sobre eles (reiniciar, parar, console). Instalação, configuração e segurança estão em [docker-agent/README.md](docker-agent/README.md). Quando o container é removido, o log some do painel: o histórico é o que o Docker mantém.

Para cadastrar um host Docker:

1. Suba o agente Docker no host e defina o token dele (veja [docker-agent/README.md](docker-agent/README.md)).
2. Em "Servidores", como admin, escolha o **Tipo** "Docker" e informe a URL base do agente (ex.: `http://logagent-docker:8080`) e o token.
3. Use "Testar conexão" para validar. Os containers do host aparecem como arquivos na tela de logs.

Nos grupos, é possível ocultar alguns containers de um host (veja abaixo).

## Grupos e permissões

O acesso aos servidores vem de **grupos**. O admin gerencia tudo nas telas "Perfis", "Grupos", "Usuários" e "Servidores".

- Um **perfil** é um papel nomeado que o admin dá a um usuário. Um usuário pode ter vários perfis.
- Um **grupo** reúne servidores, usuários e perfis, e define as ações liberadas nesses servidores. Na tela do servidor dá para escolher os grupos dele.
- **Ver** (listar arquivos e ver as últimas linhas) está sempre incluído.
- As ações opcionais, que o admin liga ou desliga, são **Buscar** (filtro e busca), **Ao vivo** (acompanhamento em tempo real) e **Baixar** (download).

O acesso de um usuário a um servidor é a **soma** de duas fontes:

1. grupos de que ele é membro direto;
2. grupos que incluem algum perfil dele.

Um usuário que não chega a um servidor por nenhum grupo não o vê.

**Containers por grupo.** Por padrão, um grupo vê todos os containers dos servidores Docker dele, como acontece com os Tomcats. Para cada servidor Docker, o admin pode marcar os containers que o grupo **não** deve ver. A lista vem ao vivo do agente; se ele estiver fora do ar, aparecem os já ocultos e dá para digitar um nome. Containers novos no host ficam visíveis até alguém ocultá-los — exceto os que casam com uma **máscara**: no campo de ocultar dá para digitar `*` (qualquer sequência) e `?` (um caractere), por exemplo `pgadmin*`. A máscara fica gravada como digitada e vale também para containers criados depois (útil no Swarm, onde o sufixo muda a cada réplica).

O acesso a um container é a **soma** dos grupos: basta um grupo do usuário que não oculte o container para ele aparecer, com as ações desse grupo. Os containers ocultos para o usuário nem aparecem na lista do visualizador. Ocultar um container encerra na hora os streams ao vivo e downloads abertos desse usuário nele. Administradores veem tudo.

Um servidor Docker que tenha containers ocultos em algum grupo não pode ter o tipo trocado até que esses grupos voltem a mostrar todos os containers.

Remover um usuário ou perfil de um grupo, tirar um servidor ou uma ação de um grupo, trocar os perfis de um usuário, desativar um usuário ou excluir um perfil ou servidor encerra na hora os streams ao vivo e os downloads abertos que dependiam dessa permissão.

Todas as mudanças em perfis, grupos e usuários ficam registradas em Auditoria, na aba "Administração".

> **Atenção ao atualizar:** usuários sem o perfil Administrador só veem os servidores a que chegam por grupos, diretamente ou pelos perfis. Depois do deploy desta versão, o admin precisa configurar os grupos; nada é concedido automaticamente.

## Perfis

- **Administrador**: perfil do sistema. Quem o tem gerencia usuários, perfis, servidores e grupos, vê a auditoria e vê todos os servidores com todas as ações, sem depender de grupos. Ele não pode ser excluído nem renomeado, nem incluído em grupos. A aplicação sempre mantém pelo menos um administrador ativo.
- **Administrador inicial**: o usuário criado na instalação (`LOGSMONITOR_ADMIN_USER`) nunca perde o perfil Administrador e nunca pode ser desativado. A senha dele pode ser redefinida por outro admin.
- **Demais perfis**: criados pelo admin, sem poder administrativo. Só dão o acesso concedido a eles por grupos.

Todo acesso permitido a logs (listar, tail, busca, stream, download) é registrado na auditoria.
