package br.isgh.logtomcat.dockeragent.docker;

import java.time.Instant;

/** Container do Docker; name sem a barra inicial, composeService = rotulo com.docker.compose.service ou null. */
public record ContainerRef(String id, String name, String composeService, boolean running, Instant created) {
}
