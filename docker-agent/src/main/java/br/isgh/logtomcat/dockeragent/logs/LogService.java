package br.isgh.logtomcat.dockeragent.logs;

import br.isgh.logtomcat.dockeragent.config.AgentProperties;
import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.docker.DockerGateway;
import br.isgh.logtomcat.dockeragent.docker.LogRequest;
import br.isgh.logtomcat.dockeragent.docker.LogSubscription;
import br.isgh.logtomcat.dockeragent.docker.Target;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.springframework.stereotype.Service;

@Service
public class LogService {

    private static final Duration TAIL_TIMEOUT = Duration.ofSeconds(30);

    private volatile Duration searchTimeout = Duration.ofSeconds(10);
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
     * Busca texto/regex no intervalo. Com from pede ao Docker desde from (varre ate maxScanLines linhas);
     * sem from pede as ultimas maxScanLines. Entradas fora de [from,to] ou sem carimbo (com filtro de tempo)
     * sao descartadas. Os primeiros limit casamentos em ordem cronologica; havendo mais, truncated=true.
     */
    public SearchResult search(String name, String text, boolean regex, LocalDateTime from, LocalDateTime to,
            int limit) {
        Pattern pattern = compile(text, regex);
        Target target = resolver.resolve(name);
        ZoneId zone = props.timezone();
        int max = props.maxScanLines();
        Instant since = from == null ? null : from.atZone(zone).toInstant();
        Instant until = to == null ? null : to.atZone(zone).toInstant();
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
