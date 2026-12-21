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

    private TargetResolver resolver(List<String> containers, List<String> services, List<String> exclude) {
        return new TargetResolver(gateway,
                new AgentProperties("t", containers, services, null, 0, 0, 0, null, null, exclude));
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

    @Test
    void wildcardListaSoOsEmExecucaoPorNomeSemExcluidos() {
        gateway.addContainer(ref("c1", "zeta", null, true, 10), List.of());
        gateway.addContainer(ref("c2", "alfa", null, true, 20), List.of());
        gateway.addContainer(ref("c3", "parado", null, false, 30), List.of());
        gateway.addContainer(ref("c4", "logagent-docker", null, true, 40), List.of());
        assertThat(resolver(List.of("*"), List.of(), List.of("logagent-docker")).exposed())
                .extracting(Exposed::name).containsExactly("alfa", "zeta");
    }

    @Test
    void wildcardAbreContainerParado() {
        gateway.addContainer(ref("c3", "parado", null, false, 30), List.of());
        assertThat(resolver(List.of("*"), List.of(), List.of()).resolve("parado").id()).isEqualTo("c3");
    }

    @Test
    void wildcardSemFallbackDoCompose() {
        gateway.addContainer(ref("c1", "proj-api-1", "api", true, 10), List.of());
        assertThatThrownBy(() -> resolver(List.of("*"), List.of(), List.of()).resolve("api"))
                .isInstanceOfSatisfying(AgentError.class, e -> assertThat(e.status()).isEqualTo(404));
    }

    @Test
    void wildcardExcluido404() {
        gateway.addContainer(ref("c1", "proxy", null, true, 10), List.of());
        assertThatThrownBy(() -> resolver(List.of("*"), List.of(), List.of("proxy")).resolve("proxy"))
                .isInstanceOfSatisfying(AgentError.class, e -> assertThat(e.code()).isEqualTo("NOT_FOUND"));
    }

    @Test
    void wildcardEscondeQuemCasaComAMascara() {
        gateway.manager(true);
        gateway.addContainer(ref("c1", "pgadmin_pgadmin.1.a53hw1n", null, true, 10), List.of());
        gateway.addContainer(ref("c2", "portainer_agent", null, true, 20), List.of());
        gateway.services.add(new ServiceRef("s1", "pgadmin_pgadmin"));
        gateway.services.add(new ServiceRef("s2", "api"));
        TargetResolver r = resolver(List.of("*"), List.of("*"), List.of("pgadmin*"));
        assertThat(r.exposed()).extracting(Exposed::name).containsExactly("portainer_agent", "api");
        for (String name : List.of("pgadmin_pgadmin.1.a53hw1n", "pgadmin_pgadmin")) {
            assertThatThrownBy(() -> r.resolve(name)).as(name)
                    .isInstanceOfSatisfying(AgentError.class, e -> assertThat(e.code()).isEqualTo("NOT_FOUND"));
        }
    }

    @Test
    void mascaraNaoAfetaListaExplicita() {
        gateway.addContainer(ref("c1", "pgadmin", null, true, 10), List.of());
        assertThat(resolver(List.of("pgadmin"), List.of(), List.of("pg*")).resolve("pgadmin").id()).isEqualTo("c1");
    }

    @Test
    void exclusaoNaoAfetaListaExplicita() {
        gateway.addContainer(ref("c1", "portal", null, true, 10), List.of());
        assertThat(resolver(List.of("portal"), List.of(), List.of("portal")).resolve("portal").id()).isEqualTo("c1");
    }

    @Test
    void servicesCuringaComManager() {
        gateway.manager(true);
        gateway.services.add(new ServiceRef("s2", "web"));
        gateway.services.add(new ServiceRef("s1", "api"));
        TargetResolver r = resolver(List.of(), List.of("*"), List.of());
        assertThat(r.exposed()).extracting(Exposed::name).containsExactly("api", "web");
        assertThat(r.resolve("web").kind()).isEqualTo(Target.Kind.SERVICE);
    }

    @Test
    void servicesCuringaSemManagerOmite() {
        gateway.services.add(new ServiceRef("s1", "api"));
        gateway.addContainer(ref("c1", "api", null, true, 10), List.of());
        TargetResolver r = resolver(List.of("*"), List.of("*"), List.of());
        assertThat(r.exposed()).extracting(Exposed::name).containsExactly("api");
        assertThat(r.resolve("api").kind()).isEqualTo(Target.Kind.CONTAINER);
    }

    @Test
    void serviceGanhaDoContainerComMesmoNome() {
        gateway.manager(true);
        gateway.services.add(new ServiceRef("s1", "api"));
        gateway.addContainer(ref("c1", "api", null, true, 10), List.of());
        gateway.addContainer(ref("c2", "db", null, true, 10), List.of());
        TargetResolver r = resolver(List.of("*"), List.of("*"), List.of());
        assertThat(r.exposed()).extracting(Exposed::name).containsExactly("db", "api");
        assertThat(r.resolve("api").kind()).isEqualTo(Target.Kind.SERVICE);
    }

    @Test
    void taskDoSwarmSomeQuandoOServiceEstaNaLista() {
        gateway.manager(true);
        gateway.services.add(new ServiceRef("s1", "stack_api"));
        gateway.addContainer(new ContainerRef("c1", "stack_api.1.abc123", null, "stack_api", true,
                Instant.ofEpochSecond(10)), List.of());
        gateway.addContainer(ref("c2", "db", null, true, 10), List.of());
        TargetResolver r = resolver(List.of("*"), List.of("*"), List.of());
        assertThat(r.exposed()).extracting(Exposed::name).containsExactly("db", "stack_api");
    }

    @Test
    void taskDoSwarmApareceSemManager() {
        gateway.services.add(new ServiceRef("s1", "stack_api"));
        gateway.addContainer(new ContainerRef("c1", "stack_api.1.abc123", null, "stack_api", true,
                Instant.ofEpochSecond(10)), List.of());
        TargetResolver r = resolver(List.of("*"), List.of("*"), List.of());
        assertThat(r.exposed()).extracting(Exposed::name).containsExactly("stack_api.1.abc123");
    }

    @Test
    void containerExplicitoPerdeParaServiceCuringa() {
        gateway.manager(true);
        gateway.services.add(new ServiceRef("s1", "api"));
        gateway.addContainer(ref("c1", "api", null, true, 10), List.of());
        TargetResolver r = resolver(List.of("api"), List.of("*"), List.of());
        assertThat(r.exposed()).extracting(Exposed::name).containsExactly("api");
        assertThat(r.resolve("api").kind()).isEqualTo(Target.Kind.SERVICE);
    }

    @Test
    void listaExplicitaMantemOrdemECriacao() {
        gateway.addContainer(ref("c1", "zeta", null, true, 10), List.of());
        TargetResolver r = resolver(List.of("zeta", "fantasma"), List.of("svc"), List.of());
        assertThat(r.exposed()).containsExactly(
                new Exposed("zeta", Instant.ofEpochSecond(10)), new Exposed("fantasma", null), new Exposed("svc", null));
    }
}
