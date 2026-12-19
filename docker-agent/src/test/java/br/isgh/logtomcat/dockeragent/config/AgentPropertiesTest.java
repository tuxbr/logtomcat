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
        assertThatThrownBy(() -> new AgentProperties("t", List.of("a"), List.of("a"), null, 0, 0, 0, null, null))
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
}
