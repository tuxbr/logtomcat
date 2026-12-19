package br.isgh.logtomcat.dockeragent.support;

import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.docker.DockerGateway;
import br.isgh.logtomcat.dockeragent.docker.LogRequest;
import br.isgh.logtomcat.dockeragent.docker.LogSubscription;
import br.isgh.logtomcat.dockeragent.docker.ServiceRef;
import br.isgh.logtomcat.dockeragent.docker.Target;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/** Gateway em memoria para os testes; as linhas brutas de cada alvo ficam em lines por id. */
public class FakeGateway implements DockerGateway {

    public String version = "27.3.1";
    public boolean swarmManager;
    /** Quando true a assinatura nunca termina (awaitCompletion espera o prazo e devolve false). */
    public volatile boolean hang;
    public final List<ContainerRef> containers = new ArrayList<>();
    public final List<ServiceRef> services = new ArrayList<>();
    public final Map<String, List<String>> lines = new HashMap<>();
    private final Map<String, RuntimeException> failures = new HashMap<>();
    private LogRequest lastRequest;

    public void addContainer(ContainerRef ref, List<String> rawLines) {
        containers.add(ref);
        lines.put(ref.id(), rawLines);
    }

    public void addService(ServiceRef ref, List<String> rawLines) {
        services.add(ref);
        lines.put(ref.id(), rawLines);
    }

    public void manager(boolean value) {
        swarmManager = value;
    }

    public void failLogs(String id, RuntimeException error) {
        failures.put(id, error);
    }

    public LogRequest lastRequest() {
        return lastRequest;
    }

    @Override
    public String version() {
        return version;
    }

    @Override
    public boolean isSwarmManager() {
        return swarmManager;
    }

    @Override
    public List<ContainerRef> containers() {
        return List.copyOf(containers);
    }

    @Override
    public Optional<ServiceRef> service(String name) {
        return services.stream().filter(s -> s.name().equals(name)).findFirst();
    }

    /**
     * Entrega as linhas do alvo. Em container respeita tail (ultimas N); em service entrega tudo, porque
     * as replicas vem intercaladas e quem corta as N mais recentes e o chamador.
     */
    @Override
    public LogSubscription logs(Target target, LogRequest request, Consumer<String> onRawLine) {
        lastRequest = request;
        RuntimeException failure = failures.get(target.id());
        if (failure != null) {
            throw failure;
        }
        List<String> all = lines.getOrDefault(target.id(), List.of());
        int from = 0;
        if (target.kind() == Target.Kind.CONTAINER && request.tail() != null) {
            from = Math.max(0, all.size() - request.tail());
        }
        all.subList(from, all.size()).forEach(onRawLine);
        return new LogSubscription() {
            @Override
            public boolean awaitCompletion(java.time.Duration timeout) throws InterruptedException {
                if (hang) {
                    Thread.sleep(timeout.toMillis());
                    return false;
                }
                return true;
            }

            @Override
            public boolean isFinished() {
                return !hang;
            }

            @Override
            public void close() {
            }
        };
    }
}
