package br.isgh.logtomcat.changelog;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Dia em que cada publicacao entrou no ar neste ambiente, gravado na primeira subida do painel com ela. */
@Component
public class ChangelogDates {
    /** O container roda em UTC, que viraria o dia as 21h. */
    private static final ZoneId ZONE = ZoneId.of("America/Fortaleza");

    private final Map<Integer, LocalDate> dates = new HashMap<>();

    @Autowired
    public ChangelogDates(ChangelogCatalog catalog, JdbcTemplate jdbc) {
        this(catalog, jdbc, Clock.systemUTC());
    }

    ChangelogDates(ChangelogCatalog catalog, JdbcTemplate jdbc, Clock clock) {
        LocalDate today = LocalDate.now(clock.withZone(ZONE));
        for (Release r : catalog.published()) {
            jdbc.update("insert into changelog_publication (release_id, published_on) values (?, ?)"
                    + " on conflict do nothing", r.id(), today);
        }
        jdbc.query("select release_id, published_on from changelog_publication",
                rs -> { dates.put(rs.getInt(1), rs.getObject(2, LocalDate.class)); });
    }

    public LocalDate of(Release release) { return dates.get(release.id()); }
}
