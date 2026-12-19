package br.isgh.logtomcat.dockeragent.config;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuracao do agente (prefixo logagent; ex.: LOGAGENT_AUTH_TOKEN, LOGAGENT_CONTAINERS). */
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
        List<String> allowedIps) {

    public AgentProperties {
        containers = clean(containers);
        services = clean(services);
        allowedIps = clean(allowedIps);
        authToken = authToken == null ? "" : authToken.trim();
        timezone = timezone == null ? ZoneId.systemDefault() : timezone;
        maxLines = maxLines <= 0 ? 10000 : maxLines;
        maxScanLines = maxScanLines <= 0 ? 200000 : maxScanLines;
        maxStreams = maxStreams <= 0 ? 10 : maxStreams;
        dockerHost = dockerHost == null || dockerHost.isBlank() ? "unix:///var/run/docker.sock" : dockerHost.trim();
        validate(containers, services);
    }

    /** Containers seguidos de services, na ordem da configuracao. */
    public List<String> names() {
        List<String> all = new ArrayList<>(containers);
        all.addAll(services);
        return List.copyOf(all);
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

    private static void validate(List<String> containers, List<String> services) {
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
        return all;
    }
}
