package br.isgh.logtomcat.dockeragent.logs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class EntryGrouperTest {

    private final EntryGrouper grouper = new EntryGrouper(ZoneId.of("America/Fortaleza"));

    private static DockerLine line(String stamp, String text) {
        return new DockerLine(Instant.parse(stamp), text);
    }

    private List<LogEntry> feed(DockerLine... lines) {
        List<LogEntry> out = new ArrayList<>();
        for (DockerLine l : lines) {
            grouper.accept(l).ifPresent(out::add);
        }
        grouper.flush().ifPresent(out::add);
        return out;
    }

    @Test
    void springBootComStackTrace() {
        List<LogEntry> r = feed(
                line("2026-12-19T19:59:56.211Z", "2026-12-19T16:59:56.211-03:00 ERROR 1 --- [main] x : falhou"),
                line("2026-12-19T19:59:56.212Z", "java.lang.IllegalStateException: boom"),
                line("2026-12-19T19:59:56.213Z", "\tat a.B.c(B.java:10)"),
                line("2026-12-19T19:59:56.214Z", ""),
                line("2026-12-19T19:59:56.215Z", "Caused by: java.io.IOException"),
                line("2026-12-19T19:59:57.000Z", "2026-12-19T16:59:57.000-03:00  INFO 1 --- [main] x : ok"));
        assertEquals(2, r.size());
        assertEquals("ERROR", r.get(0).level());
        assertEquals(LocalDateTime.parse("2026-12-19T16:59:56.211"), r.get(0).timestamp());
        assertEquals(
                "2026-12-19T16:59:56.211-03:00 ERROR 1 --- [main] x : falhou\n"
                        + "java.lang.IllegalStateException: boom\n"
                        + "\tat a.B.c(B.java:10)\n"
                        + "\n"
                        + "Caused by: java.io.IOException",
                r.get(0).text());
        assertEquals("INFO", r.get(1).level());
    }

    @Test
    void nivelNoInicio() {
        List<LogEntry> r = feed(
                line("2026-12-19T19:59:56Z", "WARN  algo"),
                line("2026-12-19T19:59:57Z", "[ERROR] x"));
        assertEquals(2, r.size());
        assertEquals("WARN", r.get(0).level());
        assertEquals("ERROR", r.get(1).level());
    }

    @Test
    void warningViraWarnESevereViraError() {
        List<LogEntry> r = feed(
                line("2026-12-19T19:59:56Z", "WARNING: a"),
                line("2026-12-19T19:59:57Z", "SEVERE: b"));
        assertEquals("WARN", r.get(0).level());
        assertEquals("ERROR", r.get(1).level());
    }

    @Test
    void nivelIgnoraCaixaEntreColchetesOuAposData() {
        List<LogEntry> r = feed(
                line("2026-12-25T23:03:02Z", "2026-12-25 23:03:02.462498+00:00 [info] <0.343817.0> ERROR no corpo"),
                line("2026-12-25T23:03:03Z", "[warning] a"),
                line("2026-12-25T23:03:04Z", "2026-12-25T23:03:04Z error b"));
        assertEquals(3, r.size());
        assertEquals("INFO", r.get(0).level());
        assertEquals("WARN", r.get(1).level());
        assertEquals("ERROR", r.get(2).level());
    }

    @Test
    void palavraDoTextoNaoAbreEntradaNemViraNivel() {
        List<LogEntry> r = feed(
                line("2026-12-25T23:03:02Z", "2026-12-25 23:03:02 conexao com error"),
                line("2026-12-25T23:03:02Z", "Error: boom"));
        assertEquals(1, r.size());
        assertNull(r.get(0).level());
    }

    @Test
    void dataEstiloCatalinaAbreEntrada() {
        List<LogEntry> r = feed(
                line("2026-12-19T19:59:56Z", "19-Dec-2026 16:59:56.211 INFO [main] x"),
                line("2026-12-19T19:59:57Z", "19-Dec-2026 16:59:57.000 SEVERE [main] y"));
        assertEquals(2, r.size());
        assertEquals("INFO", r.get(0).level());
        assertEquals("ERROR", r.get(1).level());
    }

    @Test
    void primeiraLinhaSemPadraoAbreEntrada() {
        List<LogEntry> r = feed(line("2026-12-19T19:59:56Z", "   at x"));
        assertEquals(1, r.size());
        assertNull(r.get(0).level());
    }

    @Test
    void flushDevolveAPendente() {
        assertTrue(grouper.flush().isEmpty());
        assertTrue(grouper.accept(line("2026-12-19T19:59:56Z", "INFO a")).isEmpty());
        Optional<LogEntry> e = grouper.flush();
        assertEquals("INFO a", e.orElseThrow().text());
        assertTrue(grouper.flush().isEmpty());
    }

    @Test
    void entradaMuitoGrandeDescartaExcedente() {
        grouper.accept(line("2026-12-19T19:59:56Z", "INFO inicio"));
        String big = "x".repeat(600_000);
        grouper.accept(line("2026-12-19T19:59:57Z", big));
        grouper.accept(line("2026-12-19T19:59:58Z", big));
        grouper.accept(line("2026-12-19T19:59:59Z", big));
        LogEntry e = grouper.flush().orElseThrow();
        assertTrue(e.text().length() <= 1024 * 1024);
    }
}
