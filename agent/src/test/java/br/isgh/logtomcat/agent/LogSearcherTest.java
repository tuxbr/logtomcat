package br.isgh.logtomcat.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LogSearcherTest {

    static final String SAMPLE = String.join("\n",
            "18-Dec-2026 14:00:00.000 INFO [main] org.apache.Server Iniciado",
            "18-Dec-2026 14:10:00.000 SEVERE [http-1] com.x.Servico Falha java.lang.NullPointerException",
            "\tat com.x.Servico.a(Servico.java:41)",
            "\tat com.x.Servico.b(Servico.java:42)",
            "\tat com.x.Servico.c(Servico.java:43)",
            "18-Dec-2026 14:30:00.000 WARNING [http-2] com.x.Outro Lento",
            "18-Dec-2026 15:00:00.000 INFO [main] org.apache.Server Fim",
            "");

    @TempDir Path tmp;

    EntryParser parser = new EntryParser("dd-MMM-yyyy HH:mm:ss.SSS");

    private Path arquivo(String s) throws IOException {
        return Files.write(tmp.resolve("catalina.out"), s.getBytes(StandardCharsets.UTF_8));
    }

    private LogSearcher searcher() {
        return new LogSearcher(parser, StandardCharsets.UTF_8, 1_000_000, 10_000_000);
    }

    private static SearchQuery q(String text, boolean regex) {
        return new SearchQuery(text, regex, null, null, 100);
    }

    private static LocalDateTime t(int h, int m) {
        return LocalDateTime.of(2026, 12, 18, h, m);
    }

    @Test
    void textoDevolveEntradaInteira() throws IOException {
        SearchResult r = searcher().search(arquivo(SAMPLE), q("NullPointer", false));
        assertEquals(1, r.getEntries().size());
        assertEquals(4, r.getEntries().get(0).getText().split("\n").length);
        assertEquals("SEVERE", r.getEntries().get(0).getLevel());
        assertFalse(r.isTruncated());
    }

    @Test
    void textoCaseInsensitive() throws IOException {
        assertEquals(1, searcher().search(arquivo(SAMPLE), q("nullpointer", false)).getEntries().size());
    }

    @Test
    void textoCasaEmLinhaDoStackTrace() throws IOException {
        SearchResult r = searcher().search(arquivo(SAMPLE), q("Servico.java:42", false));
        assertEquals(1, r.getEntries().size());
        assertEquals("SEVERE", r.getEntries().get(0).getLevel());
    }

    @Test
    void textoNaoInterpretaRegex() throws IOException {
        assertEquals(0, searcher().search(arquivo(SAMPLE), q("SEVERE|WARNING", false)).getEntries().size());
    }

    @Test
    void regex() throws IOException {
        assertEquals(2, searcher().search(arquivo(SAMPLE), q("SEVERE|WARNING", true)).getEntries().size());
    }

    @Test
    void regexInvalida() {
        assertThrows(IllegalArgumentException.class, () -> q("([", true).compile());
    }

    @Test
    void compileSemTextoDevolveNull() {
        assertNull(q(null, false).compile());
        assertNull(q("", true).compile());
    }

    @Test
    void intervalo() throws IOException {
        SearchResult r = searcher().search(arquivo(SAMPLE),
                new SearchQuery(null, false, t(14, 0), t(14, 30), 100));
        assertEquals(3, r.getEntries().size());
        assertEquals(t(14, 30), r.getEntries().get(2).getTimestamp());
        assertFalse(r.isTruncated());
        SearchResult r2 = searcher().search(arquivo(SAMPLE),
                new SearchQuery(null, false, t(14, 5), t(14, 29), 100));
        assertEquals(1, r2.getEntries().size());
    }

    @Test
    void intervaloIgnoraEntradaSemTimestampNoInicio() throws IOException {
        String s = "\tat com.x.Y.z(Y.java:1)\n" + SAMPLE;
        SearchResult r = searcher().search(arquivo(s), new SearchQuery(null, false, t(0, 0), null, 100));
        assertEquals(4, r.getEntries().size());
        assertTrue(r.getEntries().get(0).getTimestamp() != null);
        SearchResult semFiltro = searcher().search(arquivo(s), q(null, false));
        assertEquals(5, semFiltro.getEntries().size());
        assertNull(semFiltro.getEntries().get(0).getTimestamp());
    }

    @Test
    void limit() throws IOException {
        SearchResult r = searcher().search(arquivo(SAMPLE), new SearchQuery(null, false, null, null, 1));
        assertEquals(1, r.getEntries().size());
        assertTrue(r.isTruncated());
    }

    @Test
    void limitExatoNaoTrunca() throws IOException {
        SearchResult r = searcher().search(arquivo(SAMPLE), new SearchQuery(null, false, null, null, 4));
        assertEquals(4, r.getEntries().size());
        assertFalse(r.isTruncated());
    }

    @Test
    void maxScanBytes() throws IOException {
        LogSearcher s = new LogSearcher(parser, StandardCharsets.UTF_8, 100, 10_000_000);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 2000; i++) {
            sb.append("18-Dec-2026 14:00:00.000 INFO [main] linha ").append(i).append('\n');
        }
        SearchResult r = s.search(arquivo(sb.toString()), q(null, false));
        assertTrue(r.isTruncated());
        assertTrue(r.getEntries().size() < 2000);
    }

    @Test
    void semFiltros() throws IOException {
        SearchResult r = searcher().search(arquivo(SAMPLE), new SearchQuery(null, false, null, null, 2));
        assertEquals(2, r.getEntries().size());
        assertEquals(t(14, 0), r.getEntries().get(0).getTimestamp());
    }

    @Test
    void linhaGiganteEhTruncadaEm65536() throws IOException {
        char[] big = new char[200_000];
        Arrays.fill(big, 'x');
        String s = "18-Dec-2026 14:00:00.000 INFO " + new String(big) + "\n"
                + "18-Dec-2026 14:01:00.000 INFO depois\n";
        SearchResult r = searcher().search(arquivo(s), q(null, false));
        assertEquals(2, r.getEntries().size());
        assertEquals(65536, r.getEntries().get(0).getText().length());
        assertEquals("18-Dec-2026 14:01:00.000 INFO depois", r.getEntries().get(1).getText());
    }

    @Test
    void entradaGrandeEhLimitadaComSufixo() throws IOException {
        char[] big = new char[60_000];
        Arrays.fill(big, 'y');
        String linha = new String(big);
        StringBuilder sb = new StringBuilder("18-Dec-2026 14:00:00.000 SEVERE inicio\n");
        for (int i = 0; i < 40; i++) {
            sb.append(linha).append('\n');
        }
        SearchResult r = new LogSearcher(parser, StandardCharsets.UTF_8, 100_000_000, 10_000_000)
                .search(arquivo(sb.toString()), q(null, false));
        String text = r.getEntries().get(0).getText();
        assertTrue(text.endsWith(" \u2026[truncado]"));
        assertEquals(1, text.split("truncado", -1).length - 1);
        assertTrue(text.length() <= 1048576 + 20);
    }

    @Test
    void maxResultCharsTrunca() throws IOException {
        LogSearcher s = new LogSearcher(parser, StandardCharsets.UTF_8, 1_000_000, 150);
        SearchResult r = s.search(arquivo(SAMPLE), q(null, false));
        assertTrue(r.isTruncated());
        assertTrue(r.getEntries().size() < 4);
        long total = 0;
        for (LogEntry e : r.getEntries()) {
            total += e.getText().length();
        }
        assertTrue(total <= 150);
    }
}
