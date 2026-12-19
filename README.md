# Painel de logs do Tomcat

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
```

- `frontend/`: SPA Angular. No build, é empacotada dentro do jar do backend (`static/`), então há um único artefato.
- `backend/`: API, autenticação, cadastro de servidores, proxy dos logs e auditoria.
- `agent/`: aplicação web (.war) instalada em cada Tomcat, somente leitura. Veja [agent/README.md](agent/README.md).

Requisitos: o **backend precisa de Java 25**; o **agente roda em Java 8 ou superior** (Tomcat 9 ou 10.x).

> Aviso: com o Tomcat parado, o log não fica disponível no painel. O agente roda dentro do Tomcat, então o servidor aparece como OFFLINE (em até 30 s) e os arquivos só voltam a ser lidos quando o Tomcat subir novamente.

## Como rodar o backend

Variáveis de ambiente:

| Variável | Descrição |
|---|---|
| `LOGTOMCAT_SECRET_KEY` | Obrigatória. 32 bytes em base64, usada para cifrar os tokens dos agentes. Gere com `openssl rand -base64 32`. Guarde-a: trocá-la invalida os tokens já cadastrados. |
| `LOGTOMCAT_ADMIN_USER` | Usuário admin criado na primeira subida, quando não há nenhum usuário. |
| `LOGTOMCAT_ADMIN_PASSWORD` | Senha desse admin. |
| `SPRING_PROFILES_ACTIVE=postgres` | Opcional. Usa PostgreSQL em vez do H2. Exige `DB_URL` (ex.: `jdbc:postgresql://host:5432/logtomcat`), `DB_USER` e `DB_PASSWORD`. |

Sem o perfil `postgres`, o banco é um H2 em arquivo em `./data/logtomcat`.

```sh
export LOGTOMCAT_SECRET_KEY=$(openssl rand -base64 32)
export LOGTOMCAT_ADMIN_USER=admin
export LOGTOMCAT_ADMIN_PASSWORD='troque-esta-senha'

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
  -e LOGTOMCAT_SECRET_KEY="$(openssl rand -base64 32)" \
  -e LOGTOMCAT_ADMIN_USER=admin \
  -e LOGTOMCAT_ADMIN_PASSWORD='troque-esta-senha' \
  -v logtomcat-data:/app/data \
  logtomcat
```

- **Volume**: `/app/data` guarda o banco H2. Sem o volume, os dados se perdem ao recriar o container. Use sempre a mesma `LOGTOMCAT_SECRET_KEY` com o mesmo volume.
- **PostgreSQL**: adicione `-e SPRING_PROFILES_ACTIVE=postgres -e DB_URL=... -e DB_USER=... -e DB_PASSWORD=...`.
- **Healthcheck**: `GET /api/health` (sem login, retorna `{"status":"UP"}`), usado pelo `HEALTHCHECK` da imagem.
- **Docker Compose**: `docker-compose.yml` traz a aplicação com volume nomeado e um serviço `postgres` comentado. Defina `LOGTOMCAT_SECRET_KEY` e `LOGTOMCAT_ADMIN_PASSWORD` no ambiente ou em um `.env` e rode `docker compose up -d --build`.
- **Parada do container**: ao receber o SIGTERM, o backend fecha na hora as conexões abertas com os agentes (streams ao vivo e downloads), então o desligamento termina em poucos segundos (medido: cerca de 1,4 s com um stream aberto, saída 143) com o `docker stop` padrão. Como rede de segurança, `spring.lifecycle.timeout-per-shutdown-phase` é de 5 s, abaixo dos 10 s do Docker; clientes SSE reconectam sozinhos. O compose ainda define `stop_grace_period: 20s` por folga.
- **Rede com proxy TLS** (antivírus/proxy corporativo que intercepta HTTPS): coloque o certificado raiz (`.crt` ou `.cer`) em `docker/extra-certs/`; ele é importado nos estágios de build (Node e Maven), não vai para a imagem final nem para o git.

## Cadastrando servidores

1. Instale o agente em cada Tomcat e defina o `auth.token` (veja [agent/README.md](agent/README.md)).
2. No painel, como admin, abra "Servidores" e cadastre a URL base do agente (ex.: `http://tomcat-a:8080/logagent`) e o token.
3. Use "Testar conexão" para validar. O token é guardado cifrado com `LOGTOMCAT_SECRET_KEY`.

Restrinja o acesso ao agente por IP (somente o backend) conforme descrito em [agent/README.md](agent/README.md).

## Grupos e permissões

O acesso aos servidores vem de **perfis**, **grupos** e **acesso direto**. O admin gerencia tudo nas telas "Perfis", "Grupos", "Usuários" e "Servidores".

- Um **perfil** é um papel nomeado que o admin dá a um usuário. Um usuário pode ter vários perfis.
- Um **grupo** reúne servidores, usuários e perfis, e define as ações liberadas nesses servidores.
- O **acesso direto** é dado na tela do servidor, a um usuário ou a um perfil, sem passar por grupo.
- **Ver** (listar arquivos e ver as últimas linhas) está sempre incluído em qualquer fonte de acesso.
- As ações opcionais, que o admin liga ou desliga, são **Buscar** (filtro e busca), **Ao vivo** (acompanhamento em tempo real) e **Baixar** (download).

O acesso de um usuário a um servidor é a **soma** de quatro fontes:

1. grupos de que ele é membro direto;
2. grupos que incluem algum perfil dele;
3. acessos diretos ao próprio usuário, na tela do servidor;
4. acessos diretos a algum perfil dele, na tela do servidor.

Um usuário sem nenhuma dessas fontes para um servidor não o vê.

Remover um usuário ou perfil de um grupo, tirar um servidor ou uma ação de um grupo, retirar ou reduzir um acesso direto, trocar os perfis de um usuário, desativar um usuário ou excluir um perfil ou servidor encerra na hora os streams ao vivo e os downloads abertos que dependiam dessa permissão.

Todas as mudanças em perfis, grupos e acessos diretos ficam registradas em Auditoria, na aba "Administração".

> **Atenção ao atualizar:** usuários sem o perfil Administrador só veem os servidores a que chegam por grupos, perfis ou acesso direto. Depois do deploy desta versão, o admin precisa configurar esses acessos (grupos, perfis e acessos diretos); as migrações criam as tabelas vazias e nada é concedido automaticamente.

## Perfis

- **Administrador**: perfil do sistema. Quem o tem gerencia usuários, perfis, servidores e grupos, vê a auditoria e vê todos os servidores com todas as ações, sem depender de grupos nem de acesso direto. Ele não pode ser excluído nem renomeado, nem incluído em grupos ou em acessos diretos. A aplicação sempre mantém pelo menos um administrador ativo.
- **Demais perfis**: criados pelo admin, sem poder administrativo. Só dão o acesso concedido a eles por grupos ou por acesso direto.

Todo acesso permitido a logs (listar, tail, busca, stream, download) é registrado na auditoria.
