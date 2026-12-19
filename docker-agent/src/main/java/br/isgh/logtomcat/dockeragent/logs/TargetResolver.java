package br.isgh.logtomcat.dockeragent.logs;

import br.isgh.logtomcat.dockeragent.config.AgentProperties;
import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.docker.DockerGateway;
import br.isgh.logtomcat.dockeragent.docker.ServiceRef;
import br.isgh.logtomcat.dockeragent.docker.Target;
import br.isgh.logtomcat.dockeragent.web.AgentError;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Traduz um nome configurado em container (nome exato ou rotulo do compose) ou service do Swarm. */
@Component
public class TargetResolver {

    private final DockerGateway gateway;
    private final AgentProperties props;

    public TargetResolver(DockerGateway gateway, AgentProperties props) {
        this.gateway = gateway;
        this.props = props;
    }

    public Target resolve(String name) {
        if (!props.names().contains(name)) {
            throw notFound();
        }
        if (props.isService(name)) {
            if (!gateway.isSwarmManager()) {
                throw new AgentError(503, "NOT_A_MANAGER");
            }
            ServiceRef service = gateway.service(name).orElseThrow(TargetResolver::notFound);
            return new Target(Target.Kind.SERVICE, service.id(), name);
        }
        ContainerRef container = container(name).orElseThrow(TargetResolver::notFound);
        return new Target(Target.Kind.CONTAINER, container.id(), name);
    }

    /** Container que atende o nome: nome exato ganha; senao rotulo do compose (rodando, depois o mais novo). */
    public Optional<ContainerRef> container(String name) {
        List<ContainerRef> all = gateway.containers();
        Optional<ContainerRef> exact = all.stream().filter(c -> name.equals(c.name())).findFirst();
        if (exact.isPresent()) {
            return exact;
        }
        return all.stream()
                .filter(c -> name.equals(c.composeService()))
                .max(Comparator.comparing(ContainerRef::running)
                        .thenComparing(ContainerRef::created, Comparator.nullsFirst(Comparator.naturalOrder())));
    }

    private static AgentError notFound() {
        return new AgentError(404, "NOT_FOUND");
    }
}
