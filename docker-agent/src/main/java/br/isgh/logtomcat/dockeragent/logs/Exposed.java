package br.isgh.logtomcat.dockeragent.logs;

import java.time.Instant;

/** Item exposto pelo agente: nome e criacao do container (null para service ou container inexistente). */
public record Exposed(String name, Instant created) {
}
