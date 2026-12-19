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
        LogSearcher s = new LogSearcher(parser, StandardCharsets.UTF_8, 10_000, 10_000_000);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 2000; i++) {
            sb.append("18-Dec-2026 14:00:00.000 INFO [main] linha ").append(i).append('\n');
        }
        // com "De" a varredura começa na primeira entrada do intervalo (aqui, o início) e para no limite de bytes
        SearchResult r = s.search(arquivo(sb.toString()), new SearchQuery(null, false, t(14, 0), null, 5000));
        assertTrue(r.isTruncated());
        int n = r.getEntries().size();
        assertTrue(n > 100 && n < 2000);
        for (int i = 0; i < n; i++) {
            assertEquals("18-Dec-2026 14:00:00.000 INFO [main] linha " + i, r.getEntries().get(i).getText());
        }
    }

    @Test
    void limiteNoMeioDoStackTraceNaoDevolveEntradaCortada() throws IOException {
        StringBuilder sb = new StringBuilder("18-Dec-2026 14:00:00.000 INFO inicio\n");
        sb.append("18-Dec-2026 14:01:00.000 SEVERE falha\n");
        for (int i = 0; i < 1000; i++) {
            sb.append("\tat com.x.Y.m(Y.java:").append(i).append(")\n");
        }
        sb.append("18-Dec-2026 14:02:00.000 INFO fim\n");
        LogSearcher s = new LogSearcher(parser, StandardCharsets.UTF_8, 20_000, 10_000_000);
        SearchResult r = s.search(arquivo(sb.toString()), q(null, false));
        assertTrue(r.isTruncated());
        assertEquals(1, r.getEntries().size());
        assertEquals("INFO", r.getEntries().get(0).getLevel());
    }

    @Test
    void limiteDeBytesVaiAlemDeUmaLinhaGigante() throws IOException {
        char[] big = new char[1_000_000];
        Arrays.fill(big, 'x');
        String s = "18-Dec-2026 14:00:00.000 INFO curta\n18-Dec-2026 14:00:30.000 INFO media\n18-Dec-2026 14:01:00.000 INFO " + new String(big) + "\n";
        LogSearcher ls = new LogSearcher(parser, StandardCharsets.UTF_8, 100_000, 10_000_000);
        SearchResult r = ls.search(arquivo(s), new SearchQuery(null, false, t(14, 0), null, 100));
        assertTrue(r.isTruncated());
        assertEquals(1, r.getEntries().size());
        assertEquals("18-Dec-2026 14:00:00.000 INFO curta", r.getEntries().get(0).getText());
    }

    @Test
    void regexPatologicaRespeitaOPrazo() throws IOException {
        StringBuilder sb = new StringBuilder("18-Dec-2026 14:00:00.000 INFO ");
        for (int i = 0; i < 40; i++) {
            sb.append('a');
        }
        sb.append("b\n");
        LogSearcher ls = new LogSearcher(parser, StandardCharsets.UTF_8, 1_000_000, 10_000_000, 200);
        long t0 = System.nanoTime();
        SearchResult r = ls.search(arquivo(sb.toString()), q("(.*a){12}c", true));
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 2000);
        assertTrue(r.isTruncated());
        assertEquals(0, r.getEntries().size());
    }

    @Test
    void bytesInvalidosSaoSubstituidos() throws IOException {
        byte[] b = "18-Dec-2026 14:00:00.000 INFO Falha na a\u00e7\u00e3o\n".getBytes(StandardCharsets.ISO_8859_1);
        Path f = Files.write(tmp.resolve("iso.out"), b);
        SearchResult r = searcher().search(f, q("Falha", false));
        assertEquals(1, r.getEntries().size());
        assertTrue(r.getEntries().get(0).getText().contains("\uFFFD"));
    }

    @Test
    void limitInvalidoLancaExcecao() {
        assertThrows(IllegalArgumentException.class, () -> new SearchQuery(null, false, null, null, 0));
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

    /** Uma entrada por segundo a partir de 00:00:00; a cada 10 entradas, uma com stack trace de 5 linhas. */
    private static String grande(int entradas) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < entradas; i++) {
            LocalDateTime ts = LocalDateTime.of(2026, 12, 18, 0, 0).plusSeconds(i);
            sb.append(ts.format(java.time.format.DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm:ss.SSS",
                    java.util.Locale.ENGLISH))).append(" INFO [main] entrada ").append(i).append('\n');
            if (i % 10 == 0) {
                for (int k = 0; k < 5; k++) {
                    sb.append("\tat com.x.Y.m(Y.java:").append(i).append(")\n");
                }
            }
        }
        return sb.toString();
    }

    private static LocalDateTime seg(int i) {
        return LocalDateTime.of(2026, 12, 18, 0, 0).plusSeconds(i);
    }

    @Test
    void deAlcancaEntradasRecentesEmArquivoMaiorQueOLimite() throws IOException {
        Path f = arquivo(grande(20_000)); // ~1,3 MB
        assertTrue(Files.size(f) > 1_000_000);
        LogSearcher s = new LogSearcher(parser, StandardCharsets.UTF_8, 50_000, 10_000_000);
        SearchResult r = s.search(f, new SearchQuery(null, false, seg(19_900), null, 1000));
        assertEquals(100, r.getEntries().size());
        assertFalse(r.isTruncated());
        assertEquals(seg(19_900), r.getEntries().get(0).getTimestamp());
        assertEquals(seg(19_999), r.getEntries().get(99).getTimestamp());
        assertEquals(6, r.getEntries().get(0).getText().split("\n").length); // 19900 % 10 == 0: com stack trace
    }

    @Test
    void deNoMeioComTextoEAte() throws IOException {
        Path f = arquivo(grande(20_000));
        LogSearcher s = new LogSearcher(parser, StandardCharsets.UTF_8, 50_000, 10_000_000);
        SearchResult r = s.search(f, new SearchQuery("entrada 1234", false, seg(12_000), seg(12_400), 1000));
        assertEquals(10, r.getEntries().size()); // "entrada 12340".."entrada 12349"; "entrada 1234" fica antes do "De"
        assertEquals(seg(12_340), r.getEntries().get(0).getTimestamp());
        assertEquals(seg(12_349), r.getEntries().get(9).getTimestamp());
        assertFalse(r.isTruncated());
    }

    @Test
    void semDeArquivoMaiorQueOLimiteVarreOFinal() throws IOException {
        Path f = arquivo(grande(20_000));
        LogSearcher s = new LogSearcher(parser, StandardCharsets.UTF_8, 50_000, 10_000_000);
        SearchResult r = s.search(f, new SearchQuery(null, false, null, null, 5000));
        assertTrue(r.isTruncated()); // o início do arquivo ficou de fora
        int n = r.getEntries().size();
        assertTrue(n > 100 && n < 20_000, "entradas: " + n);
        assertEquals(seg(19_999), r.getEntries().get(n - 1).getTimestamp());
        for (LogEntry e : r.getEntries()) {
            assertTrue(e.getTimestamp() != null, "nenhuma entrada cortada no início da janela");
        }
        for (int i = 1; i < n; i++) {
            assertEquals(r.getEntries().get(i - 1).getTimestamp().plusSeconds(1), r.getEntries().get(i).getTimestamp());
        }
    }

    @Test
    void soAteEmArquivoGrandeVarreAJanelaQueTerminaNoAte() throws IOException {
        Path f = arquivo(grande(20_000));
        LogSearcher s = new LogSearcher(parser, StandardCharsets.UTF_8, 50_000, 10_000_000);
        SearchResult r = s.search(f, new SearchQuery(null, false, null, seg(15_000), 5000));
        assertTrue(r.isTruncated());
        int n = r.getEntries().size();
        assertTrue(n > 100, "entradas: " + n);
        assertEquals(seg(15_000), r.getEntries().get(n - 1).getTimestamp());
    }

    @Test
    void semDeComTextoAchaOcorrenciaRecente() throws IOException {
        Path f = arquivo(grande(20_000) + "18-Dec-2026 06:00:00.000 SEVERE [x] NullPointerException hoje\n");
        LogSearcher s = new LogSearcher(parser, StandardCharsets.UTF_8, 50_000, 10_000_000);
        SearchResult r = s.search(f, q("NullPointer", false));
        assertEquals(1, r.getEntries().size());
        assertEquals("SEVERE", r.getEntries().get(0).getLevel());
    }
}
