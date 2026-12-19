package br.isgh.logtomcat.dockeragent.support;

import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.docker.DockerGateway;
import br.isgh.logtomcat.dockeragent.docker.LogRequest;
import br.isgh.logtomcat.dockeragent.docker.LogSubscription;
import br.isgh.logtomcat.dockeragent.docker.ServiceRef;
import br.isgh.logtomcat.dockeragent.docker.Target;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/** Gateway em memoria para os testes; as linhas brutas de cada alvo vem de lines(). */
public class FakeGateway implements DockerGateway {

    public String version = "27.3.1";
    public boolean swarmManager;
    public final List<ContainerRef> containers = new ArrayList<>();
    public final List<ServiceRef> services = new ArrayList<>();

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

    @Override
    public LogSubscription logs(Target target, LogRequest request, Consumer<String> onRawLine) {
        return new LogSubscription() {
            @Override
            public boolean awaitCompletion(java.time.Duration timeout) {
                return true;
            }

            @Override
            public boolean isFinished() {
                return true;
            }

            @Override
            public void close() {
            }
        };
    }
}
