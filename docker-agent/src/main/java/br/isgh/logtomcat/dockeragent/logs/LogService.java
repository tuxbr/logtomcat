package br.isgh.logtomcat.dockeragent.logs;

import br.isgh.logtomcat.dockeragent.config.AgentProperties;
import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.docker.DockerGateway;
import br.isgh.logtomcat.dockeragent.docker.LogRequest;
import br.isgh.logtomcat.dockeragent.docker.LogSubscription;
import br.isgh.logtomcat.dockeragent.docker.Target;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class LogService {

    private static final Duration TAIL_TIMEOUT = Duration.ofSeconds(30);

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
        List<DockerLine> ordered = collected;
        if (target.kind() == Target.Kind.SERVICE) {
            // linha sem carimbo herda o da anterior; sort estavel mantem a ordem de chegada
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
            ordered = idx.stream().map(collected::get).toList();
        }
        int from = Math.max(0, ordered.size() - lines);
        return ordered.subList(from, ordered.size()).stream().map(DockerLine::text).toList();
    }
}
