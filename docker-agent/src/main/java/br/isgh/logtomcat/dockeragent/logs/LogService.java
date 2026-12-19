package br.isgh.logtomcat.dockeragent.logs;

import br.isgh.logtomcat.dockeragent.config.AgentProperties;
import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.docker.DockerGateway;
import br.isgh.logtomcat.dockeragent.docker.LogRequest;
import br.isgh.logtomcat.dockeragent.docker.LogSubscription;
import br.isgh.logtomcat.dockeragent.docker.Target;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class LogService {

    private static final Duration TAIL_TIMEOUT = Duration.ofSeconds(30);

    private static final Logger LOG = LoggerFactory.getLogger(LogService.class);

    private volatile Duration searchTimeout = Duration.ofSeconds(10);
    private volatile Duration reconnectDelay = Duration.ofSeconds(1);
    private volatile Duration retryDelay = Duration.ofSeconds(2);
    private final DockerGateway gateway;
    private final AgentProperties props;
    private final TargetResolver resolver;

    public LogService(DockerGateway gateway, AgentProperties props, TargetResolver resolver) {
        this.gateway = gateway;
        this.props = props;
        this.resolver = resolver;
    }

    /** Um item por nome configurado; size -1 (nao se aplica), lastModified = criacao do container ou 0. */
    public List<Map<String, Object>> files() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (String name : props.names()) {
            long modified = 0;
            if (!props.isService(name)) {
                modified = resolver.container(name).map(ContainerRef::created)
                        .map(c -> c == null ? 0L : c.toEpochMilli()).orElse(0L);
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", name);
            item.put("size", -1L);
            item.put("lastModified", modified);
            result.add(item);
        }
        return result;
    }

    /** Ultimas linhas sem o carimbo do Docker; em service, as N mais recentes por carimbo (sem carimbo ficam na ordem de chegada). */
    public List<String> tail(String name, int lines) {
        Target target = resolver.resolve(name);
        List<DockerLine> collected = new ArrayList<>();
        try (LogSubscription sub = gateway.logs(target, new LogRequest(lines, null, null, false),
                raw -> collected.add(DockerLine.parse(raw)))) {
            if (!sub.awaitCompletion(TAIL_TIMEOUT)) {
                throw new IllegalStateException("Tempo esgotado lendo o log de " + name);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Leitura interrompida", e);
        }
        List<DockerLine> ordered = orderForTarget(target, collected);
        int from = Math.max(0, ordered.size() - lines);
        return ordered.subList(from, ordered.size()).stream().map(DockerLine::text).toList();
    }

    /** Em service as replicas vem intercaladas: ordena por carimbo (linha sem carimbo herda o da anterior). */
    private static List<DockerLine> orderForTarget(Target target, List<DockerLine> collected) {
        if (target.kind() != Target.Kind.SERVICE) {
            return collected;
        }
        // sort estavel mantem a ordem de chegada
        List<Instant> keys = new ArrayList<>();
        Instant last = Instant.MIN;
        for (DockerLine l : collected) {
            last = l.timestamp() == null ? last : l.timestamp();
            keys.add(last);
        }
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < collected.size(); i++) {
            idx.add(i);
        }
        idx.sort(Comparator.comparing(keys::get));
        return idx.stream().map(collected::get).toList();
    }

    /** Esperas do follow: antes de reconectar e entre tentativas quando o nome nao resolve. */
    public void setReconnectDelays(Duration reconnect, Duration retry) {
        this.reconnectDelay = reconnect;
        this.retryDelay = retry;
    }

    /**
     * Escreve o log inteiro (sem carimbo, uma linha por \n, UTF-8), em streaming e na ordem de chegada do
     * Docker (tambem em service: nada e acumulado nem reordenado). Descarrega a saida a cada 200 ms para o
     * proxy ver bytes. Erros antes da primeira escrita propagam normalmente.
     */
    public void download(String name, OutputStream out) throws IOException {
        Target target = resolver.resolve(name);
        Object lock = new Object();
        AtomicReference<IOException> failure = new AtomicReference<>();
        Consumer<String> sink = raw -> {
            if (failure.get() != null) {
                return;
            }
            byte[] bytes = (DockerLine.parse(raw).text() + "\n").getBytes(StandardCharsets.UTF_8);
            synchronized (lock) {
                try {
                    out.write(bytes);
                } catch (IOException e) {
                    failure.compareAndSet(null, e);
                }
            }
        };
        try (LogSubscription sub = gateway.logs(target, new LogRequest(null, null, null, false), sink)) {
            while (!sub.awaitCompletion(Duration.ofMillis(200))) {
                if (failure.get() != null) {
                    break; // cliente foi embora
                }
                synchronized (lock) {
                    try {
                        out.flush();
                    } catch (IOException e) {
                        failure.compareAndSet(null, e);
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Download interrompido", e);
        }
        if (failure.get() != null) {
            throw failure.get();
        }
    }

    /**
     * Acompanha o log desde agora. A primeira abertura e sincrona (erros propagam); depois uma thread
     * virtual reabre a assinatura quando o Docker a encerra (container recriado, service atualizado),
     * a partir do carimbo da ultima linha entregue. onReset avisa que o fluxo recomecou em outro alvo.
     */
    public LogSubscription follow(String name, Consumer<List<String>> onLines, Runnable onReset) {
        Follower follower = new Follower(name, resolver.resolve(name), onLines, onReset);
        follower.start();
        return follower;
    }

    private final class Follower implements LogSubscription {
        private final String name;
        private final Consumer<List<String>> onLines;
        private final Runnable onReset;
        private volatile boolean closed;
        private volatile LogSubscription current;
        private volatile Instant lastTimestamp;
        private volatile Thread thread;
        private Target target;
        private Instant since = Instant.now();

        Follower(String name, Target target, Consumer<List<String>> onLines, Runnable onReset) {
            this.name = name;
            this.target = target;
            this.onLines = onLines;
            this.onReset = onReset;
        }

        void start() {
            current = open();
            thread = Thread.ofVirtual().name("follow-" + name).start(this::run);
        }

        private LogSubscription open() {
            return gateway.logs(target, new LogRequest(null, since, null, true), this::onRaw);
        }

        private void onRaw(String raw) {
            if (closed) {
                return;
            }
            DockerLine line = DockerLine.parse(raw);
            if (line.timestamp() != null) {
                lastTimestamp = line.timestamp();
            }
            onLines.accept(List.of(line.text()));
        }

        private void run() {
            boolean resetSent = false;
            try {
                while (!closed) {
                    while (!closed && !current.awaitCompletion(Duration.ofMillis(500))) {
                        // segue esperando a assinatura terminar
                    }
                    if (closed) {
                        return;
                    }
                    Thread.sleep(reconnectDelay);
                    Target resolved = null;
                    while (!closed && resolved == null) {
                        try {
                            resolved = resolver.resolve(name);
                        } catch (RuntimeException e) {
                            Thread.sleep(retryDelay); // nome sumiu (recriando); tenta de novo sem fechar
                        }
                    }
                    if (closed) {
                        return;
                    }
                    boolean changed = resolved.kind() == Target.Kind.SERVICE || !resolved.id().equals(target.id());
                    if (changed && !resetSent) {
                        onReset.run();
                        resetSent = true;
                    }
                    Instant last = lastTimestamp;
                    if (last != null) {
                        since = last.plusNanos(1);
                    }
                    target = resolved;
                    try {
                        LogSubscription opened = open();
                        current = opened;
                        if (closed) {
                            opened.close(); // close() passou enquanto abria: nao deixa vazar
                            return;
                        }
                        resetSent = false;
                    } catch (RuntimeException e) {
                        LOG.warn("logagent: falha ao reabrir o follow de {}", name, e);
                        Thread.sleep(retryDelay);
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                LogSubscription c = current;
                if (c != null) {
                    c.close(); // a ultima assinatura aberta nunca fica para tras
                }
            }
        }

        @Override
        public boolean awaitCompletion(Duration timeout) throws InterruptedException {
            Thread t = thread;
            if (t == null) {
                return true;
            }
            return t.join(timeout);
        }

        @Override
        public boolean isFinished() {
            return closed;
        }

        @Override
        public void close() {
            closed = true;
            Thread t = thread;
            if (t != null) {
                t.interrupt();
            }
            LogSubscription c = current;
            if (c != null) {
                c.close();
            }
        }
    }

    /** Prazo da busca; ao estourar, devolve o que achou com truncated=true. */
    public void setSearchTimeout(Duration timeout) {
        this.searchTimeout = timeout;
    }

    /** Compila como o SearchQuery do agente Tomcat; null quando nao ha texto. IllegalArgumentException se invalida. */
    public static Pattern compile(String text, boolean regex) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            return Pattern.compile(regex ? text : Pattern.quote(text), Pattern.CASE_INSENSITIVE);
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException("Regex inv\u00e1lida: " + e.getDescription(), e);
        }
    }

    /**
     * Busca texto/regex no intervalo. Com from pede ao Docker desde from ate to (varre ate maxScanLines linhas);
     * sem from pede as ultimas maxScanLines, sem until, e ter lido maxScanLines linhas marca truncated (o to pode
     * cair antes delas). Entradas fora de [from,to] ou sem carimbo (com filtro de tempo) sao descartadas. Os primeiros limit casamentos em ordem cronologica; havendo mais, truncated=true.
     */
    public SearchResult search(String name, String text, boolean regex, LocalDateTime from, LocalDateTime to,
            int limit) {
        Pattern pattern = compile(text, regex);
        Target target = resolver.resolve(name);
        ZoneId zone = props.timezone();
        int max = props.maxScanLines();
        Instant since = from == null ? null : from.atZone(zone).toInstant();
        // sem from (modo tail) until NAO vai ao Docker: ele corta o tail no fim do log antes de aplicar until, e uma
        // janela passada voltaria vazia sem aviso. O to e filtrado localmente pelo carimbo.
        Instant until = to == null || from == null ? null : to.atZone(zone).toInstant();
        Integer tail = from == null ? max : null;

        Object lock = new Object();
        List<DockerLine> collected = new ArrayList<>();
        boolean[] overflow = {false};
        boolean truncated = false;
        long deadline = System.nanoTime() + searchTimeout.toNanos();
        try (LogSubscription sub = gateway.logs(target, new LogRequest(tail, since, until, false), raw -> {
            synchronized (lock) {
                if (collected.size() >= max && from != null) {
                    overflow[0] = true;
                } else if (!overflow[0]) {
                    collected.add(DockerLine.parse(raw));
                }
            }
        })) {
            while (true) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    truncated = true;
                    break;
                }
                if (sub.awaitCompletion(Duration.ofNanos(Math.min(left, 100_000_000L)))) {
                    break;
                }
                synchronized (lock) {
                    if (overflow[0]) {
                        break;
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Busca interrompida", e);
        }
        List<DockerLine> lines;
        synchronized (lock) {
            lines = new ArrayList<>(collected);
            if (overflow[0] || (from == null && lines.size() >= max)) {
                truncated = true;
            }
        }
        lines = orderForTarget(target, lines);
        if (from == null && lines.size() > max) {
            lines = lines.subList(lines.size() - max, lines.size());
        }

        List<LogEntry> result = new ArrayList<>();
        EntryGrouper grouper = new EntryGrouper(zone);
        boolean[] stop = {false};
        java.util.function.Consumer<LogEntry> sink = e -> {
            if (stop[0] || !matches(e, pattern, from, to)) {
                return;
            }
            if (result.size() >= limit) {
                stop[0] = true;
                return;
            }
            result.add(e);
        };
        for (DockerLine l : lines) {
            grouper.accept(l).ifPresent(sink);
            if (stop[0]) {
                break;
            }
        }
        if (!stop[0]) {
            grouper.flush().ifPresent(sink);
        }
        return new SearchResult(result, truncated || stop[0]);
    }

    private static boolean matches(LogEntry e, Pattern pattern, LocalDateTime from, LocalDateTime to) {
        if ((from != null || to != null) && (e.timestamp() == null
                || (from != null && e.timestamp().isBefore(from))
                || (to != null && e.timestamp().isAfter(to)))) {
            return false;
        }
        return pattern == null || pattern.matcher(e.text()).find();
    }
}
