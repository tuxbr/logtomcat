package br.isgh.logtomcat.dockeragent.docker;

import br.isgh.logtomcat.dockeragent.config.AgentProperties;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.LogContainerCmd;
import com.github.dockerjava.api.command.LogSwarmObjectCmd;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.StreamType;
import com.github.dockerjava.api.model.SwarmInfo;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.httpclient5.ApacheDockerHttpClient;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Gateway real sobre a Engine API. Chama somente GET: /version, /info, /containers/json,
 * /containers/{id}/json, /containers/{id}/logs, /services e /services/{id}/logs.
 */
@Component
public class DockerJavaGateway implements DockerGateway {

    private static final String COMPOSE_SERVICE = "com.docker.compose.service";
    private static final String SWARM_SERVICE = "com.docker.swarm.service.name";
    /** Tempo maximo esperando o Docker aceitar (ou recusar) a abertura do log. */
    private static final Duration OPEN_TIMEOUT = Duration.ofSeconds(15);

    private final DockerClient client;

    @Autowired
    public DockerJavaGateway(AgentProperties props) {
        this(props.dockerHost());
    }

    public DockerJavaGateway(String dockerHost) {
        DefaultDockerClientConfig config = DefaultDockerClientConfig
                .createDefaultConfigBuilder()
                .withDockerHost(dockerHost)
                .build();
        ApacheDockerHttpClient http = new ApacheDockerHttpClient.Builder()
                .dockerHost(config.getDockerHost())
                .sslConfig(config.getSSLConfig())
                .connectionTimeout(Duration.ofSeconds(10))
                .responseTimeout(Duration.ZERO) // streams de follow ficam abertos
                .build();
        this.client = DockerClientImpl.getInstance(config, http);
    }

    @Override
    public String version() {
        return client.versionCmd().exec().getVersion();
    }

    @Override
    public boolean isSwarmManager() {
        SwarmInfo swarm = client.infoCmd().exec().getSwarm();
        return swarm != null && Boolean.TRUE.equals(swarm.getControlAvailable());
    }

    @Override
    public List<ContainerRef> containers() {
        List<ContainerRef> result = new ArrayList<>();
        for (Container c : client.listContainersCmd().withShowAll(true).exec()) {
            String[] names = c.getNames();
            if (names == null || names.length == 0) {
                continue;
            }
            String name = names[0].startsWith("/") ? names[0].substring(1) : names[0];
            Map<String, String> labels = c.getLabels();
            String compose = labels == null ? null : labels.get(COMPOSE_SERVICE);
            String swarm = labels == null ? null : labels.get(SWARM_SERVICE);
            Long created = c.getCreated();
            result.add(new ContainerRef(c.getId(), name, compose, swarm, "running".equalsIgnoreCase(c.getState()),
                    created == null ? null : Instant.ofEpochSecond(created)));
        }
        return result;
    }

    @Override
    public Optional<ServiceRef> service(String name) {
        return client.listServicesCmd().withNameFilter(List.of(name)).exec().stream()
                .filter(s -> s.getSpec() != null && name.equals(s.getSpec().getName()))
                .map(s -> new ServiceRef(s.getId(), s.getSpec().getName()))
                .findFirst();
    }

    @Override
    public List<ServiceRef> services() {
        return client.listServicesCmd().exec().stream()
                .filter(s -> s.getSpec() != null && s.getSpec().getName() != null)
                .map(s -> new ServiceRef(s.getId(), s.getSpec().getName()))
                .toList();
    }

    @Override
    public LogSubscription logs(Target target, LogRequest request, Consumer<String> onRawLine) {
        LineAssembler assembler = new LineAssembler(onRawLine, request);
        Subscription sub = new Subscription(assembler);
        try {
            if (target.kind() == Target.Kind.SERVICE) {
                LogSwarmObjectCmd cmd = client.logServiceCmd(target.id())
                        .withTimestamps(true).withStdout(true).withStderr(true).withFollow(request.follow());
                if (request.tail() != null) {
                    cmd.withTail(request.tail());
                }
                if (request.since() != null) {
                    cmd.withSince(seconds(request.since(), false));
                }
                cmd.exec(sub);
            } else {
                LogContainerCmd cmd = client.logContainerCmd(target.id())
                        .withTimestamps(true).withStdOut(true).withStdErr(true).withFollowStream(request.follow());
                if (request.tail() != null) {
                    cmd.withTail(request.tail());
                }
                if (request.since() != null) {
                    cmd.withSince(seconds(request.since(), false));
                }
                if (request.until() != null) {
                    cmd.withUntil(seconds(request.until(), true));
                }
                cmd.exec(sub);
            }
            sub.awaitOpen();
        } catch (RuntimeException e) {
            sub.close();
            throw translate(e);
        }
        return sub;
    }

    private static int seconds(Instant instant, boolean ceil) {
        long s = instant.getEpochSecond();
        if (ceil && instant.getNano() > 0) {
            s++;
        }
        return (int) Math.max(0, Math.min(s, Integer.MAX_VALUE));
    }

    private static RuntimeException translate(RuntimeException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String msg = t.getMessage();
            if (msg != null && msg.contains("does not support reading")) {
                return new LogDriverUnsupportedException(msg, e);
            }
        }
        return e;
    }

    /** Remonta linhas por stream (stdout/stderr) a partir dos frames e aplica o filtro por carimbo. */
    static final class LineAssembler {
        private final Consumer<String> sink;
        private final Instant since;
        private final Instant until;
        private final Map<StreamType, ByteArrayOutputStream> buffers = new EnumMap<>(StreamType.class);

        LineAssembler(Consumer<String> sink, LogRequest request) {
            this.sink = sink;
            this.since = request.since();
            this.until = request.until();
        }

        synchronized void accept(Frame frame) {
            byte[] payload = frame.getPayload();
            if (payload == null || payload.length == 0) {
                return;
            }
            ByteArrayOutputStream buf = buffers.computeIfAbsent(frame.getStreamType(),
                    k -> new ByteArrayOutputStream());
            int start = 0;
            for (int i = 0; i < payload.length; i++) {
                if (payload[i] == '\n') {
                    buf.write(payload, start, i - start);
                    emit(buf);
                    start = i + 1;
                }
            }
            buf.write(payload, start, payload.length - start);
        }

        /** Descarrega o que sobrou sem \n (ultima linha sem quebra). */
        synchronized void flush() {
            for (ByteArrayOutputStream buf : buffers.values()) {
                if (buf.size() > 0) {
                    emit(buf);
                }
            }
        }

        private void emit(ByteArrayOutputStream buf) {
            String line = buf.toString(StandardCharsets.UTF_8);
            buf.reset();
            Instant ts = stamp(line);
            if (ts != null && ((since != null && ts.isBefore(since)) || (until != null && !ts.isBefore(until)))) {
                return; // since/until da API tem granularidade de segundo
            }
            sink.accept(line);
        }

        private static Instant stamp(String line) {
            int space = line.indexOf(' ');
            String head = space < 0 ? line : line.substring(0, space);
            if (head.length() >= 20 && head.charAt(10) == 'T') {
                try {
                    return Instant.parse(head);
                } catch (DateTimeParseException e) {
                    return null;
                }
            }
            return null;
        }
    }

    private static final class Subscription extends ResultCallback.Adapter<Frame> implements LogSubscription {
        private final LineAssembler assembler;
        private final CountDownLatch opened = new CountDownLatch(1);
        private final CountDownLatch done = new CountDownLatch(1);
        private final AtomicBoolean closed = new AtomicBoolean();
        private volatile Throwable failure;

        Subscription(LineAssembler assembler) {
            this.assembler = assembler;
        }

        @Override
        public void onStart(Closeable closeable) {
            super.onStart(closeable);
            opened.countDown();
        }

        @Override
        public void onNext(Frame frame) {
            assembler.accept(frame);
        }

        @Override
        public void onError(Throwable throwable) {
            if (!closed.get()) {
                failure = throwable;
            }
            opened.countDown();
            done.countDown();
            super.onError(throwable);
        }

        @Override
        public void onComplete() {
            if (!closed.get()) {
                assembler.flush();
            }
            opened.countDown();
            done.countDown();
            super.onComplete();
        }

        /** Espera a resposta de abertura; erro de abertura (ex.: 404, driver sem leitura) propaga. */
        void awaitOpen() {
            try {
                if (!opened.await(OPEN_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                    throw new IllegalStateException("Tempo esgotado abrindo o log no Docker");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Abertura do log interrompida", e);
            }
            Throwable t = failure;
            if (t != null) {
                throw t instanceof RuntimeException r ? r : new IllegalStateException(t.getMessage(), t);
            }
        }

        @Override
        public boolean awaitCompletion(Duration timeout) throws InterruptedException {
            return done.await(timeout.toNanos(), TimeUnit.NANOSECONDS);
        }

        @Override
        public boolean isFinished() {
            return done.getCount() == 0;
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            try {
                super.close();
            } catch (IOException e) {
                // fechando: nada a fazer
            } finally {
                done.countDown();
            }
        }
    }
}
