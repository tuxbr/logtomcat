package br.isgh.logtomcat.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TailReaderTest {

    @TempDir Path tmp;

    private Path arquivo(byte[] conteudo) throws IOException {
        return Files.write(tmp.resolve("catalina.out"), conteudo);
    }

    private Path arquivo(String conteudo) throws IOException {
        return arquivo(conteudo.getBytes(StandardCharsets.UTF_8));
    }

    private TailReader utf8() {
        return new TailReader(StandardCharsets.UTF_8);
    }

    @Test void ultimasN() throws IOException {
        assertEquals(Arrays.asList("c", "d"), utf8().tail(arquivo("a\nb\nc\nd\n"), 2));
    }

    @Test void semQuebraNoFim() throws IOException {
        assertEquals(Arrays.asList("b", "c"), utf8().tail(arquivo("a\nb\nc"), 2));
    }

    @Test void menosLinhasQueN() throws IOException {
        assertEquals(Collections.singletonList("a"), utf8().tail(arquivo("a\n"), 500));
    }

    @Test void vazio() throws IOException {
        assertEquals(Collections.emptyList(), utf8().tail(arquivo(""), 5));
    }

    @Test void nNaoPositivoDevolveVazio() throws IOException {
        assertEquals(Collections.emptyList(), utf8().tail(arquivo("a\n"), 0));
    }

    @Test void crlf() throws IOException {
        assertEquals(Arrays.asList("a", "b"), utf8().tail(arquivo("a\r\nb\r\n"), 5));
    }

    @Test void linhasVaziasNoMeioSaoPreservadas() throws IOException {
        assertEquals(Arrays.asList("a", "", "b"), utf8().tail(arquivo("a\n\nb\n"), 3));
    }

    @Test void linhaMaiorQueBloco() throws IOException {
        StringBuilder grande = new StringBuilder();
        for (int i = 0; i < 100_000; i++) grande.append('x');
        List<String> r = utf8().tail(arquivo(grande + "\nfim\n"), 2);
        assertEquals(2, r.size());
        assertEquals(grande.toString(), r.get(0));
        assertEquals("fim", r.get(1));
    }

    @Test void utf8MultibyteNaFronteiraDeBloco() throws IOException {
        // "ç" ocupa 2 bytes; 40_000 deles atravessam a fronteira de 64 KiB
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 40_000; i++) sb.append('ç');
        List<String> r = utf8().tail(arquivo(sb + "\nfim\n"), 2);
        assertEquals(sb.toString(), r.get(0));
    }

    @Test void iso88591EBytesInvalidos() throws IOException {
        Path f = arquivo("ação\n".getBytes(StandardCharsets.ISO_8859_1));
        assertEquals(Collections.singletonList("ação"), new TailReader(Charset.forName("ISO-8859-1")).tail(f, 1));
        List<String> r = utf8().tail(f, 1);
        assertTrue(r.get(0).indexOf('\uFFFD') >= 0);
    }

    @Test void naoLeArquivoInteiro() throws IOException {
        Path f = tmp.resolve("grande.out");
        try (RandomAccessFile raf = new RandomAccessFile(f.toFile(), "rw")) {
            raf.setLength(2L * 1024 * 1024 * 1024);
            raf.seek(raf.length());
            raf.write("\nx\ny\n".getBytes(StandardCharsets.UTF_8));
        }
        long ini = System.nanoTime();
        List<String> r = utf8().tail(f, 2);
        long ms = (System.nanoTime() - ini) / 1_000_000;
        assertEquals(Arrays.asList("x", "y"), r);
        assertTrue(ms < 1000, "demorou " + ms + " ms");
    }
}
