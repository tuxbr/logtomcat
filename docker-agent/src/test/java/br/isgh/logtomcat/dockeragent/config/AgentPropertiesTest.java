package br.isgh.logtomcat.dockeragent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class AgentPropertiesTest {

    private static AgentProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("logagent", AgentProperties.class);
    }

    @Test
    void nomeNasDuasListasImpedeASubida() {
        assertThatThrownBy(() -> new AgentProperties("t", List.of("a"), List.of("a"), null, 0, 0, 0, null, null, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("a");
    }

    @Test
    void listasSeparadasPorVirgulaComEspacos() {
        AgentProperties p = bind(Map.of("logagent.containers", "chatbot-api, portal"));
        assertThat(p.containers()).containsExactly("chatbot-api", "portal");
    }

    @Test
    void padroes() {
        AgentProperties p = bind(Map.of());
        assertThat(p.maxLines()).isEqualTo(10000);
        assertThat(p.maxScanLines()).isEqualTo(200000);
        assertThat(p.maxStreams()).isEqualTo(10);
        assertThat(p.dockerHost()).isEqualTo("unix:///var/run/docker.sock");
    }

    @Test
    void namesSaoContainersSeguidosDeServices() {
        AgentProperties p = bind(Map.of("logagent.containers", "c1,c2", "logagent.services", "s1"));
        assertThat(p.names()).containsExactly("c1", "c2", "s1");
        assertThat(p.isService("s1")).isTrue();
        assertThat(p.isService("c1")).isFalse();
    }

    @Test
    void curingaNosContainers() {
        AgentProperties p = bind(Map.of("logagent.containers", "*"));
        assertThat(p.allContainers()).isTrue();
        assertThat(p.allServices()).isFalse();
        assertThat(p.names()).isEmpty();
        assertThat(p.mayExpose("qualquer")).isTrue();
    }

    @Test
    void curingaNosServices() {
        AgentProperties p = bind(Map.of("logagent.services", "*", "logagent.containers", "portal"));
        assertThat(p.allServices()).isTrue();
        assertThat(p.names()).containsExactly("portal");
    }

    @Test
    void curingaComOutrosNomesImpedeASubida() {
        assertThatThrownBy(() -> bind(Map.of("logagent.containers", "*,portal")))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasStackTraceContaining("*");
        assertThatThrownBy(() -> bind(Map.of("logagent.services", "svc,*")))
                .hasRootCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void exclusao() {
        AgentProperties p = bind(Map.of("logagent.containers", "*", "logagent.exclude", "logagent-docker, proxy"));
        assertThat(p.exclude()).containsExactly("logagent-docker", "proxy");
        assertThat(p.excluded("proxy")).isTrue();
        assertThat(p.excluded("portal")).isFalse();
    }

    @Test
    void exclusaoPorMascara() {
        AgentProperties p = bind(Map.of("logagent.containers", "*", "logagent.exclude", "pgadmin*, web.?"));
        assertThat(p.excluded("pgadmin_pgadmin.1.a53hw1n")).isTrue();
        assertThat(p.excluded("web.1")).isTrue();
        assertThat(p.excluded("web.12")).isFalse();
        assertThat(p.excluded("portainer_agent")).isFalse();
    }

    @Test
    void exclusaoDeTasksDoSwarm() {
        AgentProperties p = bind(Map.of("logagent.containers", "*",
                "logagent.exclude", "docker-proxy, logagent-docker, portainer*, logagent_*"));
        assertThat(p.excluded("portainer_agent.fs7q4xqn29wq4v0psk")).isTrue();
        assertThat(p.excluded("portainer_portainer.1.jyg0g7kz6pygsp2")).isTrue();
        assertThat(p.excluded("logagent_docker-proxy.1.g7q893vjbb2l0085eahzs63oj")).isTrue();
        assertThat(p.excluded("logagent_logagent.1.qp442vqwxuhvirio")).isTrue();
        assertThat(p.excluded("chatbot-api_chatbot-api.1.0045d")).isFalse();
    }

    @Test
    void listaVaziaNaoECuringa() {
        AgentProperties p = bind(Map.of("logagent.containers", ""));
        assertThat(p.allContainers()).isFalse();
        assertThat(p.mayExpose("qualquer")).isFalse();
    }
}
