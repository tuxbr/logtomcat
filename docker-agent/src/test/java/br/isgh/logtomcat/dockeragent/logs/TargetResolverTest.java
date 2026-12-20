package br.isgh.logtomcat.dockeragent.logs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.isgh.logtomcat.dockeragent.config.AgentProperties;
import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.docker.ServiceRef;
import br.isgh.logtomcat.dockeragent.docker.Target;
import br.isgh.logtomcat.dockeragent.support.FakeGateway;
import br.isgh.logtomcat.dockeragent.web.AgentError;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class TargetResolverTest {

    private final FakeGateway gateway = new FakeGateway();

    private TargetResolver resolver(List<String> containers, List<String> services) {
        return new TargetResolver(gateway, new AgentProperties("t", containers, services, null, 0, 0, 0, null, null, null));
    }

    private static ContainerRef ref(String id, String name, String compose, boolean running, long created) {
        return new ContainerRef(id, name, compose, running, Instant.ofEpochSecond(created));
    }

    @Test
    void nomeExato() {
        gateway.addContainer(ref("c1", "chatbot-api", null, false, 10), List.of());
        gateway.addContainer(ref("c2", "outro", null, true, 20), List.of());
        Target t = resolver(List.of("chatbot-api"), List.of()).resolve("chatbot-api");
        assertThat(t.id()).isEqualTo("c1");
        assertThat(t.kind()).isEqualTo(Target.Kind.CONTAINER);
    }

    @Test
    void rotuloDoCompose() {
        gateway.addContainer(ref("c1", "proj-api-1", "api", false, 10), List.of());
        gateway.addContainer(ref("c2", "proj-api-2", "api", true, 20), List.of());
        assertThat(resolver(List.of("api"), List.of()).resolve("api").id()).isEqualTo("c2");
    }

    @Test
    void rotuloSemNenhumRodandoPegaOMaisRecente() {
        gateway.addContainer(ref("c1", "proj-api-1", "api", false, 30), List.of());
        gateway.addContainer(ref("c2", "proj-api-2", "api", false, 20), List.of());
        assertThat(resolver(List.of("api"), List.of()).resolve("api").id()).isEqualTo("c1");
    }

    @Test
    void nomeExatoGanhaDoRotulo() {
        gateway.addContainer(ref("c1", "proj-api-1", "api", true, 20), List.of());
        gateway.addContainer(ref("c2", "api", null, false, 10), List.of());
        assertThat(resolver(List.of("api"), List.of()).resolve("api").id()).isEqualTo("c2");
    }

    @Test
    void foraDaConfiguracao404() {
        gateway.addContainer(ref("c1", "outro", null, true, 10), List.of());
        assertThatThrownBy(() -> resolver(List.of("chatbot-api"), List.of()).resolve("outro"))
                .isInstanceOfSatisfying(AgentError.class, e -> {
                    assertThat(e.status()).isEqualTo(404);
                    assertThat(e.code()).isEqualTo("NOT_FOUND");
                });
    }

    @Test
    void inexistente404() {
        assertThatThrownBy(() -> resolver(List.of("chatbot-api"), List.of()).resolve("chatbot-api"))
                .isInstanceOfSatisfying(AgentError.class, e -> assertThat(e.status()).isEqualTo(404));
        gateway.manager(true);
        assertThatThrownBy(() -> resolver(List.of(), List.of("svc")).resolve("svc"))
                .isInstanceOfSatisfying(AgentError.class, e -> assertThat(e.code()).isEqualTo("NOT_FOUND"));
    }

    @Test
    void serviceSemManager503() {
        gateway.services.add(new ServiceRef("s1", "svc"));
        assertThatThrownBy(() -> resolver(List.of(), List.of("svc")).resolve("svc"))
                .isInstanceOfSatisfying(AgentError.class, e -> {
                    assertThat(e.status()).isEqualTo(503);
                    assertThat(e.code()).isEqualTo("NOT_A_MANAGER");
                });
    }

    @Test
    void serviceComManager() {
        gateway.manager(true);
        gateway.services.add(new ServiceRef("s1", "svc"));
        Target t = resolver(List.of(), List.of("svc")).resolve("svc");
        assertThat(t.kind()).isEqualTo(Target.Kind.SERVICE);
        assertThat(t.id()).isEqualTo("s1");
    }
}
