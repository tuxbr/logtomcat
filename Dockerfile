# syntax=docker/dockerfile:1

# 1) Frontend (Angular 21)
FROM node:22 AS frontend
WORKDIR /build/frontend
# CAs extras opcionais (veja o estagio do Maven): o Node as usa via NODE_EXTRA_CA_CERTS
COPY docker/extra-certs/ /tmp/extra-certs/
RUN for f in /tmp/extra-certs/*.crt /tmp/extra-certs/*.cer; do \
      if [ -f "$f" ]; then openssl x509 -inform DER -in "$f" -out "$f.pem" 2>/dev/null \
        || cp "$f" "$f.pem"; cat "$f.pem" >> /tmp/extra-ca.pem; fi; \
    done; touch /tmp/extra-ca.pem
ENV NODE_EXTRA_CA_CERTS=/tmp/extra-ca.pem
RUN npm install -g npm@11.6.2 --no-audit --no-fund
COPY frontend/package.json frontend/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund --fetch-retries=5 --fetch-retry-mintimeout=2000
COPY frontend/ ./
RUN npm run build

# 2) Backend (Spring Boot 4 / Java 25), com o frontend ja compilado dentro de static/
FROM maven:3-eclipse-temurin-25 AS backend
WORKDIR /build/backend
# CAs extras opcionais (ex.: proxy/antivirus corporativo que intercepta TLS): coloque arquivos
# .crt/.cer em docker/extra-certs/ (ignorados pelo git). Sao importados so neste estagio de build.
COPY docker/extra-certs/ /tmp/extra-certs/
RUN for f in /tmp/extra-certs/*.crt /tmp/extra-certs/*.cer; do \
      if [ -f "$f" ]; then keytool -importcert -noprompt -trustcacerts -cacerts -storepass changeit \
        -alias "extra-$(basename "$f")" -file "$f"; fi; \
    done
COPY backend/pom.xml ./
COPY backend/src ./src
COPY --from=frontend /build/frontend/dist/frontend/browser ./src/main/resources/static
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -Dfrontend.skip=true -DskipTests package \
    && cp target/logtomcat-*.jar /build/app.jar

# 3) Runtime
FROM eclipse-temurin:25-jre
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system logtomcat && useradd --system --gid logtomcat --home-dir /app logtomcat \
    && mkdir -p /app/data && chown -R logtomcat:logtomcat /app
WORKDIR /app
COPY --from=backend --chown=logtomcat:logtomcat /build/app.jar /app/app.jar
USER logtomcat
# H2 em arquivo: ./data/logtomcat relativo a /app
VOLUME /app/data
EXPOSE 8080
# LOGSMONITOR_SECRET_KEY (obrigatoria), LOGSMONITOR_ADMIN_USER, LOGSMONITOR_ADMIN_PASSWORD
# SPRING_PROFILES_ACTIVE=postgres + DB_URL, DB_USER, DB_PASSWORD para usar PostgreSQL
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD curl -fsS http://localhost:8080/api/health || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
