package br.isgh.logtomcat;

import static org.assertj.core.api.Assertions.assertThat;

import br.isgh.logtomcat.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** Garante que o Flyway roda na subida (sem a auto-configuracao do Boot 4 o schema simplesmente nao existiria). */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:flyway-check;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "logsmonitor.admin.user=root", "logsmonitor.admin.password=segredo123"})
class FlywayMigrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;

    @Test
    void v3CriaPerfilAdministradorEConverteAdmins() {
        assertThat(jdbc.queryForList("select name from profile where system_profile = true", String.class))
                .containsExactly("Administrador");
        assertThat(jdbc.queryForObject(
                "select count(*) from information_schema.columns where table_name = 'app_user' and column_name = 'role'",
                Integer.class)).isZero();
        assertThat(users.findWithProfilesByUsername("root")).get().satisfies(u -> assertThat(u.isAdmin()).isTrue());
    }

    @Test
    void migracoesRodaramNaSubidaECriaramOAdmin() {
        Integer applied = jdbc.queryForObject(
                "select count(*) from \"flyway_schema_history\" where \"success\" = true", Integer.class);
        assertThat(applied).isGreaterThanOrEqualTo(1);
        for (String table : new String[] {"app_user", "server", "audit_event", "access_group",
                "access_group_action", "access_group_server", "access_group_user", "admin_audit_event"}) {
            assertThat(jdbc.queryForObject("select count(*) from " + table, Integer.class)).isNotNull();
        }
        assertThat(jdbc.queryForObject("select count(*) from access_group", Integer.class)).isZero();
        assertThat(users.findWithProfilesByUsername("root")).get().satisfies(u -> {
            assertThat(u.getUsername()).isEqualTo("root");
        });
    }

    @Test
    void bootstrapMarcaAdminInicial() {
        assertThat(jdbc.queryForObject("select initial_admin from app_user where username = 'root'", Boolean.class))
                .isTrue();
        assertThat(users.findWithProfilesByUsername("root")).get()
                .satisfies(u -> assertThat(u.isInitialAdmin()).isTrue());
    }
}
