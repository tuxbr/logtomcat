package br.isgh.logtomcat.dockeragent.support;

import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.docker.DockerGateway;
import br.isgh.logtomcat.dockeragent.docker.LogRequest;
import br.isgh.logtomcat.dockeragent.docker.LogSubscription;
import br.isgh.logtomcat.dockeragent.docker.ServiceRef;
import br.isgh.logtomcat.dockeragent.docker.Target;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
    public final List<ContainerRef> containers = new CopyOnWriteArrayList<>();
    public final List<ServiceRef> services = new CopyOnWriteArrayList<>();
    public final Map<String, List<String>> lines = new ConcurrentHashMap<>();
    private final Map<String, RuntimeException> failures = new ConcurrentHashMap<>();
    private volatile LogRequest lastRequest;
    /** Assinaturas follow abertas (inclusive as ja encerradas/fechadas), na ordem de abertura. */
    private final List<FollowSub> follows = new CopyOnWriteArrayList<>();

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

    /** Entrega linhas brutas as assinaturas follow ainda ativas do alvo. */
    public void emit(String id, String... raw) {
        for (FollowSub sub : follows) {
            if (sub.id.equals(id) && sub.active()) {
                for (String line : raw) {
                    sub.consumer.accept(line);
                }
            }
        }
    }

    /** Encerra (como o Docker ao recriar o container) as assinaturas follow ativas do alvo. */
    public void endFollows(String id) {
        follows.stream().filter(f -> f.id.equals(id)).forEach(f -> f.done.countDown());
    }

    /** Quantas assinaturas follow ativas (nem encerradas nem fechadas) o alvo tem. */
    public long activeFollows(String id) {
        return follows.stream().filter(f -> f.id.equals(id) && f.active()).count();
    }

    /** Quantas assinaturas (qualquer tipo) ja foram fechadas pelo chamador. */
    public long closedCount() {
        return follows.stream().filter(f -> f.closed).count() + plainClosed.get();
    }

    private final java.util.concurrent.atomic.AtomicInteger plainClosed = new java.util.concurrent.atomic.AtomicInteger();

    /** O nome passa a resolver para outro container (o antigo some). */
    public void replaceContainer(String name, ContainerRef novo, List<String> rawLines) {
        containers.removeIf(c -> name.equals(c.name()));
        addContainer(novo, rawLines);
    }

    /** Esquece as assinaturas follow e as contagens de fechamento (isolamento entre testes). */
    public void resetFollows() {
        follows.clear();
        plainClosed.set(0);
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

    @Override
    public List<ServiceRef> services() {
        return List.copyOf(services);
    }

    /**
     * Entrega as linhas do alvo. Em container respeita tail (ultimas N); em service entrega tudo, porque
     * as replicas vem intercaladas e quem corta as N mais recentes e o chamador. since/until filtram pelo
     * carimbo depois do tail, como o Docker.
     */
    @Override
    public LogSubscription logs(Target target, LogRequest request, Consumer<String> onRawLine) {
        lastRequest = request;
        RuntimeException failure = failures.get(target.id());
        if (failure != null) {
            throw failure;
        }
        if (request.follow()) {
            FollowSub sub = new FollowSub(target.id(), onRawLine);
            follows.add(sub);
            return sub;
        }
        List<String> all = lines.getOrDefault(target.id(), List.of());
        int from = 0;
        if (target.kind() == Target.Kind.CONTAINER && request.tail() != null) {
            from = Math.max(0, all.size() - request.tail());
        }
        // como o Docker: o tail corta o fim do log ANTES de filtrar since/until pelo carimbo
        all.subList(from, all.size()).stream().filter(raw -> inWindow(raw, request)).forEach(onRawLine);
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
                plainClosed.incrementAndGet();
            }
        };
    }

    private static boolean inWindow(String raw, LogRequest request) {
        java.time.Instant ts = br.isgh.logtomcat.dockeragent.logs.DockerLine.parse(raw).timestamp();
        if (ts == null) {
            return true;
        }
        return (request.since() == null || !ts.isBefore(request.since()))
                && (request.until() == null || !ts.isAfter(request.until()));
    }

    /** Assinatura follow: termina quando o teste manda (endFollows) ou quando o chamador fecha. */
    private static final class FollowSub implements LogSubscription {
        final String id;
        final Consumer<String> consumer;
        final CountDownLatch done = new CountDownLatch(1);
        volatile boolean closed;

        FollowSub(String id, Consumer<String> consumer) {
            this.id = id;
            this.consumer = consumer;
        }

        boolean active() {
            return !closed && done.getCount() > 0;
        }

        @Override
        public boolean awaitCompletion(Duration timeout) throws InterruptedException {
            return done.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
        }

        @Override
        public boolean isFinished() {
            return done.getCount() == 0;
        }

        @Override
        public void close() {
            closed = true;
            done.countDown();
        }
    }
}
