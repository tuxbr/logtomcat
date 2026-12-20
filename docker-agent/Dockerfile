# syntax=docker/dockerfile:1

# 1) Build (Spring Boot 4 / Java 25)
FROM maven:3-eclipse-temurin-25 AS build
WORKDIR /build
COPY pom.xml ./
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -DskipTests package \
    && cp target/logtomcat-docker-agent-*.jar /build/app.jar

# 2) Runtime
FROM eclipse-temurin:25-jre
RUN groupadd --system logagent && useradd --system --gid logagent --home-dir /app logagent \
    && mkdir -p /app && chown logagent:logagent /app
WORKDIR /app
COPY --from=build --chown=logagent:logagent /build/app.jar /app/app.jar
# usuario nao root; o acesso ao docker.sock vem do group_add (GID do socket no host), veja o README
USER logagent
EXPOSE 8080
# LOGAGENT_AUTH_TOKEN (obrigatoria), LOGAGENT_CONTAINERS, LOGAGENT_SERVICES ("*" = todos), LOGAGENT_EXCLUDE,
# LOGAGENT_DOCKER_HOST ...
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
