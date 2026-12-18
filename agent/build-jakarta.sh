#!/usr/bin/env bash
# Converte target/logagent.war (javax.servlet) em target/logagent-jakarta.war (jakarta.servlet)
# usando a ferramenta oficial Apache Tomcat jakartaee-migration.
set -euo pipefail

VERSION="1.0.8"
cd "$(dirname "$0")"

SRC="target/logagent.war"
DST="target/logagent-jakarta.war"
JAR="target/jakartaee-migration-${VERSION}-shaded.jar"
URL="https://repo1.maven.org/maven2/org/apache/tomcat/jakartaee-migration/${VERSION}/jakartaee-migration-${VERSION}-shaded.jar"

if [ ! -f "$SRC" ]; then
  echo "ERRO: $SRC não encontrado. Rode 'mvn package' antes." >&2
  exit 1
fi

if [ ! -f "$JAR" ]; then
  echo "Baixando $URL"
  # --ssl-no-revoke evita falha de verificação de revogação em Windows/Git Bash
  curl -fsSL --ssl-no-revoke -o "$JAR.tmp" "$URL"
  mv "$JAR.tmp" "$JAR"
fi

rm -f "$DST"
java -jar "$JAR" "$SRC" "$DST"
echo "Gerado: $DST"
