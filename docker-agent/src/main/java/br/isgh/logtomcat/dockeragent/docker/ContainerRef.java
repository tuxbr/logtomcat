package br.isgh.logtomcat.dockeragent.docker;

import java.time.Instant;

/**
 * Container do Docker; name sem a barra inicial, composeService = rotulo com.docker.compose.service ou null,
 * swarmService = rotulo com.docker.swarm.service.name (container que e task de um service) ou null.
 */
public record ContainerRef(String id, String name, String composeService, String swarmService, boolean running,
        Instant created) {

    public ContainerRef(String id, String name, String composeService, boolean running, Instant created) {
        this(id, name, composeService, null, running, created);
    }
}
