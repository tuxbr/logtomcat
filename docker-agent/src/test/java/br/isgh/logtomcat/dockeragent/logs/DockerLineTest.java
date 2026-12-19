package br.isgh.logtomcat.dockeragent.logs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class DockerLineTest {

    @Test
    void extraiCarimboComNanosETexto() {
        DockerLine l = DockerLine.parse("2026-12-19T19:59:56.211234567Z hello");
        assertEquals(Instant.parse("2026-12-19T19:59:56.211234567Z"), l.timestamp());
        assertEquals("hello", l.text());
    }

    @Test
    void removeQuebraDeLinhaEPreservaAcentos() {
        DockerLine l = DockerLine.parse("2026-12-19T19:59:56.2Z ação ñ\n");
        assertEquals("ação ñ", l.text());
        assertEquals("x", DockerLine.parse("2026-12-19T19:59:56Z x\r\n").text());
    }

    @Test
    void textoVazioAposCarimbo() {
        DockerLine l = DockerLine.parse("2026-12-19T19:59:56Z ");
        assertEquals("", l.text());
    }

    @Test
    void semCarimboValidoViraTextoPuro() {
        DockerLine l = DockerLine.parse("sem carimbo aqui\n");
        assertNull(l.timestamp());
        assertEquals("sem carimbo aqui", l.text());
    }
}
