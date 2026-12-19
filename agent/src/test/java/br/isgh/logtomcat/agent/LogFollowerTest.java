package br.isgh.logtomcat.agent;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LogFollowerTest {

    @TempDir Path dir;
    LogFiles files;
    LocalDate day = LocalDate.of(2026, 12, 18);
    Path log;
    LogFollower f;

    @BeforeEach
    void setUp() throws IOException {
        files = new LogFiles(dir);
        log = dir.resolve("catalina.2026-12-18.log");
        Files.write(log, "antigo\n".getBytes(StandardCharsets.UTF_8));
        f = new LogFollower(files, log.getFileName().toString(), StandardCharsets.UTF_8, () -> day);
    }

    void append(String s) throws IOException {
        Files.write(log, s.getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
    }

    @Test void semNovidade() { assertTrue(f.poll().isEmpty()); }

    @Test void arquivoInexistenteNoConstrutor() {
        assertThrows(IllegalArgumentException.class,
                () -> new LogFollower(files, "catalina.out", StandardCharsets.UTF_8, () -> day));
    }

    @Test void linhasNovas() throws IOException {
        append("x\ny\n");
        List<FollowEvent> ev = f.poll();
        assertEquals(1, ev.size());
        assertEquals(FollowEvent.Type.LINES, ev.get(0).getType());
        assertEquals(Arrays.asList("x", "y"), ev.get(0).getLines());
        assertTrue(f.poll().isEmpty());
    }

    @Test void linhaIncompletaEsperaQuebra() throws IOException {
        append("x");
        assertTrue(f.poll().isEmpty());
        append("yz\r\n");
        assertEquals(Arrays.asList("xyz"), f.poll().get(0).getLines());
    }

    @Test void truncadoCopytruncate() throws IOException {
        Files.write(log, "novo\n".getBytes(StandardCharsets.UTF_8));
        List<FollowEvent> ev = f.poll();
        assertEquals(2, ev.size());
        assertEquals(FollowEvent.Type.RESET, ev.get(0).getType());
        assertEquals(Arrays.asList("novo"), ev.get(1).getLines());
    }

    @Test void rotacaoDoDia() throws IOException {
        append("ultima\n");
        day = LocalDate.of(2026, 12, 19);
        Files.write(dir.resolve("catalina.2026-12-19.log"), new byte[0]);
        List<FollowEvent> ev = f.poll();
        assertEquals(2, ev.size());
        assertEquals(Arrays.asList("ultima"), ev.get(0).getLines());
        assertEquals(FollowEvent.Type.ROTATED, ev.get(1).getType());
        assertEquals("catalina.2026-12-19.log", ev.get(1).getFile());
        assertTrue(f.poll().isEmpty());
    }

    @Test void arquivoDeDiaAnteriorNaoRotaciona() throws IOException {
        Path ontem = dir.resolve("catalina.2026-12-17.log");
        Files.write(ontem, "velho\n".getBytes(StandardCharsets.UTF_8));
        LogFollower o = new LogFollower(files, "catalina.2026-12-17.log", StandardCharsets.UTF_8, () -> day);
        assertTrue(o.poll().isEmpty());
        Files.write(ontem, "mais\n".getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
        List<FollowEvent> ev = o.poll();
        assertEquals(1, ev.size());
        assertEquals(Arrays.asList("mais"), ev.get(0).getLines());
        day = LocalDate.of(2026, 12, 19);
        Files.write(dir.resolve("catalina.2026-12-19.log"), new byte[0]);
        assertTrue(o.poll().isEmpty());
    }

    @Test void arquivoDeOntemSemArquivoDeHojeAindaRotaciona() throws IOException {
        day = LocalDate.of(2026, 12, 19); // virou o dia, mas o Tomcat ainda nao criou o arquivo novo
        LogFollower o = new LogFollower(files, "catalina.2026-12-18.log", StandardCharsets.UTF_8, () -> day);
        assertTrue(o.poll().isEmpty());
        Files.write(dir.resolve("catalina.2026-12-19.log"), new byte[0]);
        List<FollowEvent> ev = o.poll();
        assertEquals(1, ev.size());
        assertEquals("catalina.2026-12-19.log", ev.get(0).getFile());
    }

    @Test void catalinaOutNuncaRotaciona() throws IOException {
        Path out = dir.resolve("catalina.out");
        Files.write(out, "a\n".getBytes(StandardCharsets.UTF_8));
        Files.write(dir.resolve("catalina.2026-12-19.log"), new byte[0]);
        day = LocalDate.of(2026, 12, 19);
        LogFollower o = new LogFollower(files, "catalina.out", StandardCharsets.UTF_8, () -> day);
        assertTrue(o.poll().isEmpty());
    }

    @Test void arquivoSumiuEVoltaMenor() throws IOException {
        Files.delete(log);
        assertTrue(f.poll().isEmpty());
        Files.write(log, "n\n".getBytes(StandardCharsets.UTF_8));
        List<FollowEvent> ev = f.poll();
        assertEquals(FollowEvent.Type.RESET, ev.get(0).getType());
        assertEquals(Arrays.asList("n"), ev.get(1).getLines());
    }

    @Test void limitaLeituraPorPoll() throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 300000; i++) sb.append("linha de teste\n");
        append(sb.toString());
        int total = 0, polls = 0;
        List<FollowEvent> ev;
        while (!(ev = f.poll()).isEmpty()) {
            polls++;
            for (FollowEvent e : ev) total += e.getLines().size();
        }
        assertEquals(300000, total);
        assertTrue(polls > 1);
    }

    @Test void linhaGiganteEhQuebrada() throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 70000; i++) sb.append('a');
        append(sb.toString() + "\n");
        List<FollowEvent> ev = f.poll();
        List<String> lines = ev.get(0).getLines();
        assertEquals(2, lines.size());
        assertEquals(65536, lines.get(0).length());
        assertEquals(70000 - 65536, lines.get(1).length());
    }

    @Test void bytesInvalidosViramSubstituicao() throws IOException {
        Files.write(log, new byte[] {(byte) 0xFF, '\n'}, StandardOpenOption.APPEND);
        assertEquals("\uFFFD", f.poll().get(0).getLines().get(0));
    }

    @Test void rotacaoEsperaEsgotarBacklogGrande() throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 300000; i++) sb.append("linha de teste\n");
        append(sb.toString());
        day = LocalDate.of(2026, 12, 19);
        Files.write(dir.resolve("catalina.2026-12-19.log"), new byte[0]);
        int total = 0;
        boolean rotatedSeen = false;
        for (int i = 0; i < 10 && !rotatedSeen; i++) {
            for (FollowEvent e : f.poll()) {
                if (e.getType() == FollowEvent.Type.ROTATED) {
                    rotatedSeen = true;
                    assertEquals(300000, total);
                } else {
                    total += e.getLines().size();
                }
            }
        }
        assertTrue(rotatedSeen);
    }

    @Test void linhaParcialEmitidaAntesDeRotacionar() throws IOException {
        append("parcial");
        day = LocalDate.of(2026, 12, 19);
        Files.write(dir.resolve("catalina.2026-12-19.log"), new byte[0]);
        List<FollowEvent> ev = f.poll();
        assertEquals(2, ev.size());
        assertEquals(Arrays.asList("parcial"), ev.get(0).getLines());
        assertEquals(FollowEvent.Type.ROTATED, ev.get(1).getType());
    }

    @Test void resetLimpaBufferParcial() throws IOException {
        append("abc");
        assertTrue(f.poll().isEmpty());
        Files.write(log, "z\n".getBytes(StandardCharsets.UTF_8));
        List<FollowEvent> ev = f.poll();
        assertEquals(FollowEvent.Type.RESET, ev.get(0).getType());
        assertEquals(Arrays.asList("z"), ev.get(1).getLines());
    }
}
