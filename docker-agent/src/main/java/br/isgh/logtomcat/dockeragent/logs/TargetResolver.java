package br.isgh.logtomcat.dockeragent.logs;

import br.isgh.logtomcat.dockeragent.config.AgentProperties;
import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.docker.DockerGateway;
import br.isgh.logtomcat.dockeragent.docker.ServiceRef;
import br.isgh.logtomcat.dockeragent.docker.Target;
import br.isgh.logtomcat.dockeragent.web.AgentError;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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

    /**
     * O que a listagem mostra: containers e depois services. Nomes das listas na ordem configurada; nomes do
     * curinga por nome (containers so em execucao; services so com manager), sem os excluidos. Um container
     * com o mesmo nome de um service exposto nao aparece (o service ganha), nem a task de um service exposto.
     */
    public List<Exposed> exposed() {
        List<ContainerRef> all = props.allContainers() || !props.containers().isEmpty() ? gateway.containers() : List.of();
        List<String> services = exposedServices();
        Set<String> serviceNames = new HashSet<>(services);
        List<Exposed> result = new ArrayList<>();
        if (props.allContainers()) {
            all.stream()
                    .filter(c -> c.running() && !props.excluded(c.name()) && !serviceNames.contains(c.name())
                            && !serviceNames.contains(c.swarmService()))
                    .sorted(Comparator.comparing(ContainerRef::name))
                    .forEach(c -> result.add(new Exposed(c.name(), c.created())));
        } else {
            for (String name : props.containers()) {
                if (!serviceNames.contains(name)) {
                    result.add(new Exposed(name, container(all, name).map(ContainerRef::created).orElse(null)));
                }
            }
        }
        services.forEach(name -> result.add(new Exposed(name, null)));
        return result;
    }

    private List<String> exposedServices() {
        if (!props.allServices()) {
            return props.services();
        }
        if (!gateway.isSwarmManager()) {
            return List.of();
        }
        return gateway.services().stream().map(ServiceRef::name)
                .filter(name -> !props.excluded(name)).sorted().toList();
    }

    /**
     * Ordem: service nomeado; service do curinga (com manager); container nomeado (nome exato ou rotulo do
     * compose); container do curinga (nome exato, qualquer estado). Fora disso, 404.
     */
    public Target resolve(String name) {
        if (props.isService(name)) {
            if (!gateway.isSwarmManager()) {
                throw new AgentError(503, "NOT_A_MANAGER");
            }
            ServiceRef service = gateway.service(name).orElseThrow(TargetResolver::notFound);
            return new Target(Target.Kind.SERVICE, service.id(), name);
        }
        if (props.allServices() && !props.excluded(name) && gateway.isSwarmManager()) {
            Optional<ServiceRef> service = gateway.service(name);
            if (service.isPresent()) {
                return new Target(Target.Kind.SERVICE, service.get().id(), name);
            }
        }
        if (props.containers().contains(name)) {
            ContainerRef container = container(name).orElseThrow(TargetResolver::notFound);
            return new Target(Target.Kind.CONTAINER, container.id(), name);
        }
        if (props.allContainers() && !props.excluded(name)) {
            return gateway.containers().stream().filter(c -> name.equals(c.name())).findFirst()
                    .map(c -> new Target(Target.Kind.CONTAINER, c.id(), name))
                    .orElseThrow(TargetResolver::notFound);
        }
        throw notFound();
    }

    /** Container que atende o nome: nome exato ganha; senao rotulo do compose (rodando, depois o mais novo). */
    public Optional<ContainerRef> container(String name) {
        return container(gateway.containers(), name);
    }

    private static Optional<ContainerRef> container(List<ContainerRef> all, String name) {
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
