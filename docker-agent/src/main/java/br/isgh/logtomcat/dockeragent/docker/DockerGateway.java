package br.isgh.logtomcat.dockeragent.docker;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

public interface DockerGateway {

    String version();

    boolean isSwarmManager();

    List<ContainerRef> containers();

    Optional<ServiceRef> service(String name);

    /** Todos os services do Swarm; so chamar quando isSwarmManager(). */
    List<ServiceRef> services();

    LogSubscription logs(Target target, LogRequest request, Consumer<String> onRawLine);
}
