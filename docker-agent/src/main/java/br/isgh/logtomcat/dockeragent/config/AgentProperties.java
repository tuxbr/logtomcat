package br.isgh.logtomcat.dockeragent.config;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuracao do agente (prefixo logagent; ex.: LOGAGENT_AUTH_TOKEN, LOGAGENT_CONTAINERS).
 * containers/services aceitam o curinga "*" sozinho (todos); exclude esconde nomes vindos do curinga (nome exato
 * ou mascara com * e ?, ver {@link NameMask}).
 */
@ConfigurationProperties("logagent")
public record AgentProperties(
        String authToken,
        List<String> containers,
        List<String> services,
        ZoneId timezone,
        int maxLines,
        int maxScanLines,
        int maxStreams,
        String dockerHost,
        List<String> allowedIps,
        List<String> exclude) {

    public static final String WILDCARD = "*";

    public AgentProperties {
        containers = clean(containers);
        services = clean(services);
        allowedIps = clean(allowedIps);
        exclude = clean(exclude);
        authToken = authToken == null ? "" : authToken.trim();
        timezone = timezone == null ? ZoneId.systemDefault() : timezone;
        maxLines = maxLines <= 0 ? 10000 : maxLines;
        maxScanLines = maxScanLines <= 0 ? 200000 : maxScanLines;
        maxStreams = maxStreams <= 0 ? 10 : maxStreams;
        dockerHost = dockerHost == null || dockerHost.isBlank() ? "unix:///var/run/docker.sock" : dockerHost.trim();
        validate(containers, services);
    }

    /** Containers seguidos de services nomeados, na ordem da configuracao (sem o curinga). */
    public List<String> names() {
        return List.copyOf(names(containers, services));
    }

    /** LOGAGENT_CONTAINERS=*: todos os containers. */
    public boolean allContainers() {
        return isWildcard(containers);
    }

    /** LOGAGENT_SERVICES=*: todos os services do Swarm. */
    public boolean allServices() {
        return isWildcard(services);
    }

    /** Nome escondido do curinga por nome exato ou mascara (nao afeta as listas nomeadas). */
    public boolean excluded(String name) {
        for (String pattern : exclude) {
            if (NameMask.matches(pattern, name)) return true;
        }
        return false;
    }

    /** O nome pode estar exposto: esta nas listas ou ha curinga (a resolucao decide de fato). */
    public boolean mayExpose(String name) {
        return allContainers() || allServices() || names().contains(name);
    }

    public boolean isService(String name) {
        return services.contains(name);
    }

    private static List<String> clean(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream().filter(v -> v != null && !v.isBlank()).map(String::trim).toList();
    }

    private static boolean isWildcard(List<String> values) {
        return values.equals(List.of(WILDCARD));
    }

    private static void validate(List<String> containers, List<String> services) {
        for (List<String> list : List.of(containers, services)) {
            if (list.contains(WILDCARD) && list.size() > 1) {
                throw new IllegalStateException("O curinga " + WILDCARD + " deve ser o unico valor da lista: " + list);
            }
        }
        Set<String> seen = new HashSet<>();
        for (String name : names(containers, services)) {
            if (!seen.add(name)) {
                throw new IllegalStateException("Nome configurado mais de uma vez em containers/services: " + name);
            }
        }
    }

    private static List<String> names(List<String> containers, List<String> services) {
        List<String> all = new ArrayList<>(containers);
        all.addAll(services);
        all.remove(WILDCARD);
        all.remove(WILDCARD);
        return all;
    }
}
