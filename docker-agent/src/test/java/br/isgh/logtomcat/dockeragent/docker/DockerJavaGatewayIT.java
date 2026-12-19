package br.isgh.logtomcat.dockeragent.docker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

/** Integracao com o Docker local (DOCKER_HOST ou o padrao da plataforma); e pulado quando nao ha Docker. */
@EnabledIf("dockerAvailable")
class DockerJavaGatewayIT {

    private static final String NAME = "logagent-it-alpine";
    private static final String NAME_NONE = "logagent-it-nolog";

    private static DockerJavaGateway gateway;

    static String host() {
        String env = System.getenv("DOCKER_HOST");
        if (env != null && !env.isBlank()) {
            return env;
        }
        return System.getProperty("os.name").toLowerCase().contains("win")
                ? "npipe:////./pipe/docker_engine" : "unix:///var/run/docker.sock";
    }

    static boolean dockerAvailable() {
        try {
            return !new DockerJavaGateway(host()).version().isBlank();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static void cli(String... args) throws Exception {
        List<String> cmd = new java.util.ArrayList<>(List.of("docker"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        p.waitFor(120, TimeUnit.SECONDS);
    }

    @BeforeAll
    static void start() throws Exception {
        gateway = new DockerJavaGateway(host());
        cli("rm", "-f", NAME, NAME_NONE);
        cli("pull", "-q", "alpine");
        cli("run", "-d", "--name", NAME, "alpine", "sh", "-c",
                "echo ol\u00e1; echo erro >&2; printf 'parte1'; printf 'parte2\\nx\\ny\\n'; sleep 60");
        cli("run", "-d", "--name", NAME_NONE, "--log-driver", "none", "alpine", "sleep", "60");
        Thread.sleep(2000);
    }

    @AfterAll
    static void stop() throws Exception {
        cli("rm", "-f", NAME, NAME_NONE);
    }

    @Test
    void versionNaoVazia() {
        assertThat(gateway.version()).isNotBlank();
    }

    @Test
    void naoEManagerNoDockerLocal() {
        // apenas executa /info sem falhar
        gateway.isSwarmManager();
    }

    @Test
    void encontraContainer() {
        assertThat(gateway.containers()).anySatisfy(c -> {
            assertThat(c.name()).isEqualTo(NAME);
            assertThat(c.running()).isTrue();
            assertThat(c.created()).isNotNull();
        });
    }

    @Test
    void serviceInexistenteVazio() {
        try {
            assertThat(gateway.service("nao-existe-xyz")).isEmpty();
        } catch (RuntimeException e) {
            // Docker fora do Swarm: /services devolve erro; aceitavel
        }
    }

    private List<String> read(LogRequest req, String name) throws Exception {
        List<String> lines = new CopyOnWriteArrayList<>();
        ContainerRef ref = gateway.containers().stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();
        try (LogSubscription sub = gateway.logs(new Target(Target.Kind.CONTAINER, ref.id(), name), req, lines::add)) {
            assertThat(sub.awaitCompletion(Duration.ofSeconds(15)) || req.follow()).isTrue();
        }
        return lines;
    }

    @Test
    void tailDevolveLinhasComCarimboDesmultiplexadas() throws Exception {
        List<String> lines = read(new LogRequest(10, null, null, false), NAME).stream()
                .filter(l -> !l.endsWith(" ao-vivo")).toList(); // o teste de follow acrescenta uma linha
        assertThat(lines).hasSize(5);
        assertThat(lines).allSatisfy(l -> assertThat(l).matches("^\\d{4}-\\d\\d-\\d\\dT\\S+ .*"));
        List<String> texts = lines.stream().map(l -> l.substring(l.indexOf(' ') + 1)).toList();
        assertThat(texts).containsExactlyInAnyOrder("ol\u00e1", "erro", "parte1parte2", "x", "y");
    }

    @Test
    void tailLimita() throws Exception {
        assertThat(read(new LogRequest(2, null, null, false), NAME)).hasSize(2);
    }

    @Test
    void sinceFuturoNaoDevolveNada() throws Exception {
        assertThat(read(new LogRequest(null, Instant.now().plusSeconds(3600), null, false), NAME)).isEmpty();
    }

    @Test
    void untilPassadoNaoDevolveNada() throws Exception {
        assertThat(read(new LogRequest(null, null, Instant.now().minusSeconds(3600), false), NAME)).isEmpty();
    }

    @Test
    void followRecebeLinhaNova() throws Exception {
        List<String> lines = new CopyOnWriteArrayList<>();
        ContainerRef ref = gateway.containers().stream().filter(c -> c.name().equals(NAME)).findFirst().orElseThrow();
        Instant since = Instant.now();
        try (LogSubscription sub = gateway.logs(new Target(Target.Kind.CONTAINER, ref.id(), NAME),
                new LogRequest(null, since, null, true), lines::add)) {
            cli("exec", NAME, "sh", "-c", "echo ao-vivo > /proc/1/fd/1");
            long end = System.currentTimeMillis() + 10000;
            while (lines.isEmpty() && System.currentTimeMillis() < end) {
                Thread.sleep(100);
            }
            assertThat(sub.isFinished()).isFalse();
            sub.close();
            sub.close();
            assertThat(sub.isFinished()).isTrue();
        }
        assertThat(lines).anyMatch(l -> l.endsWith(" ao-vivo"));
    }

    @Test
    void driverSemLeituraViraExcecaoDedicada() throws IOException {
        ContainerRef ref = gateway.containers().stream().filter(c -> c.name().equals(NAME_NONE)).findFirst()
                .orElseThrow();
        assertThatThrownBy(() -> gateway.logs(new Target(Target.Kind.CONTAINER, ref.id(), NAME_NONE),
                new LogRequest(10, null, null, false), l -> { }))
                .isInstanceOf(LogDriverUnsupportedException.class);
    }
}
