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

**JDK e Maven.** O `mvnw` (no Windows, `mvnw.cmd`) baixa e usa o Maven 3.9.11, então não é preciso ter o Maven instalado. O projeto exige Java 25. Se o `JAVA_HOME` da máquina apontar para um JDK mais antigo (que precisa ser no mínimo o 8, para rodar o próprio Maven), o perfil `jdk25-toolchain` do `pom.xml` entra sozinho e compila, testa e roda com o JDK 25 declarado em `~/.m2/toolchains.xml`:

```xml
<toolchains>
  <toolchain>
    <type>jdk</type>
    <provides><version>25</version></provides>
    <configuration><jdkHome>C:\Java\jdk-25.0.5.1+2</jdkHome></configuration>
  </toolchain>
</toolchains>
```

Com o `JAVA_HOME` já no 25, como no Dockerfile, o perfil não entra e o toolchain não é necessário.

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

## Perfis

- **ADMIN**: gerencia usuários e servidores e vê a auditoria.
- **LEITOR**: consulta logs dos servidores cadastrados.

Todo acesso a logs (listar, tail, busca, stream, download) é registrado na auditoria.
