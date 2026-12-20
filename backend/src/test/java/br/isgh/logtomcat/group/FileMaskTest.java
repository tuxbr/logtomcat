package br.isgh.logtomcat.group;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FileMaskTest {
    @Test
    void nomeSemCuringaCasaSoIgual() {
        assertThat(FileMask.matches("pgadmin", "pgadmin")).isTrue();
        assertThat(FileMask.matches("pgadmin", "pgadmin_pgadmin")).isFalse();
    }

    @Test
    void asteriscoCasaQualquerSequencia() {
        assertThat(FileMask.matches("pgadmin*", "pgadmin_pgadmin.1.a53hw1n")).isTrue();
        assertThat(FileMask.matches("pgadmin*", "pgadmin")).isTrue();
        assertThat(FileMask.matches("pgadmin*", "portainer_agent")).isFalse();
        assertThat(FileMask.matches("*_worker-pdf*", "pdf-processing_worker-pdf.2.x")).isTrue();
        assertThat(FileMask.matches("*rabbitmq", "pdf-processing_rabbitmq.1.abc")).isFalse();
        assertThat(FileMask.matches("a*b*c", "axxbyybzzc")).isTrue();
        assertThat(FileMask.matches("*", "qualquer")).isTrue();
    }

    @Test
    void interrogacaoCasaUmCaractere() {
        assertThat(FileMask.matches("web.?", "web.1")).isTrue();
        assertThat(FileMask.matches("web.?", "web.12")).isFalse();
    }

    @Test
    void mascaraOcultaContainerNoAcesso() {
        UserAccess access = new UserAccess(false, Map.of(1L, new UserAccess.ServerGrant(List.of(
                new UserAccess.Rule(EnumSet.noneOf(ServerAction.class), Set.of("pgadmin*"))))));
        assertThat(access.canSee(1L, "pgadmin_pgadmin.1.a53hw1n")).isFalse();
        assertThat(access.canSee(1L, "portainer_agent")).isTrue();
    }
}
