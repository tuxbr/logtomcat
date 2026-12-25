package br.isgh.logtomcat.changelog;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.json.JsonMapper;

class ChangelogDatesTest {
    private final ChangelogCatalog catalog =
            new ChangelogCatalog(new ClassPathResource("changelog-test.json"), JsonMapper.builder().build());
    private JdbcTemplate jdbc;

    @BeforeEach
    void database() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V14__data_das_novidades.sql")).execute(source);
        jdbc = new JdbcTemplate(source);
    }

    /** Sobe o painel no instante informado. */
    private ChangelogDates start(String instant) {
        return new ChangelogDates(catalog, jdbc, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
    }

    private Release release(int id) {
        return catalog.published().stream().filter(r -> r.id() == id).findFirst().orElseThrow();
    }

    @Test
    void novidadeRecebeADataDaPrimeiraSubidaEReiniciarNaoMuda() {
        assertThat(start("2027-01-10T15:00:00Z").of(release(7))).isEqualTo(LocalDate.of(2027, 1, 10));
        assertThat(start("2027-01-20T15:00:00Z").of(release(7))).isEqualTo(LocalDate.of(2027, 1, 10));
    }

    @Test
    void usaODiaLocalMesmoComOServidorEmUtc() {
        assertThat(start("2027-01-11T01:00:00Z").of(release(7))).isEqualTo(LocalDate.of(2027, 1, 10));
    }

    @Test
    void novidadesAnterioresAoRegistroMantemAData() {
        ChangelogDates dates = start("2027-01-10T15:00:00Z");
        assertThat(dates.of(release(1))).isEqualTo(LocalDate.of(2026, 12, 24));
        assertThat(dates.of(release(2))).isEqualTo(LocalDate.of(2026, 12, 25));
    }

    /** O rascunho so ganha data quando for publicado. */
    @Test
    void rascunhoNaoERegistrado() {
        start("2027-01-10T15:00:00Z");
        assertThat(jdbc.queryForList("select release_id from changelog_publication", Integer.class))
                .containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6, 7);
    }
}
