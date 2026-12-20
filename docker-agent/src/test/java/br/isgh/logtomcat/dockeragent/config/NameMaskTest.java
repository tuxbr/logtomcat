package br.isgh.logtomcat.dockeragent.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NameMaskTest {
    @Test
    void nomeSemCuringaCasaSoIgual() {
        assertThat(NameMask.matches("pgadmin", "pgadmin")).isTrue();
        assertThat(NameMask.matches("pgadmin", "pgadmin_pgadmin")).isFalse();
    }

    @Test
    void asteriscoCasaQualquerSequencia() {
        assertThat(NameMask.matches("pgadmin*", "pgadmin_pgadmin.1.a53hw1n")).isTrue();
        assertThat(NameMask.matches("pgadmin*", "pgadmin")).isTrue();
        assertThat(NameMask.matches("pgadmin*", "portainer_agent")).isFalse();
        assertThat(NameMask.matches("*_worker-pdf*", "pdf-processing_worker-pdf.2.x")).isTrue();
        assertThat(NameMask.matches("*rabbitmq", "pdf-processing_rabbitmq.1.abc")).isFalse();
        assertThat(NameMask.matches("a*b*c", "axxbyybzzc")).isTrue();
        assertThat(NameMask.matches("*", "qualquer")).isTrue();
    }

    @Test
    void interrogacaoCasaUmCaractere() {
        assertThat(NameMask.matches("web.?", "web.1")).isTrue();
        assertThat(NameMask.matches("web.?", "web.12")).isFalse();
    }

    @Test
    void diferenciaMaiusculas() {
        assertThat(NameMask.matches("PgAdmin*", "pgadmin_1")).isFalse();
    }
}
