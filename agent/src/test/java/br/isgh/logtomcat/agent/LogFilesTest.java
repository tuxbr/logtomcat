package br.isgh.logtomcat.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LogFilesTest {

    @TempDir Path tmp;
    LogFiles files;

    @BeforeEach
    void preparar() throws IOException {
        Path logs = Files.createDirectory(tmp.resolve("logs"));
        for (String n : Arrays.asList("catalina.out", "catalina.2026-12-17.log", "catalina.2026-12-18.log",
                "localhost.2026-12-18.log", "catalina.2026-12-18.log.gz")) {
            Files.write(logs.resolve(n), "x\n".getBytes("UTF-8"));
        }
        Files.write(tmp.resolve("segredo.txt"), "s".getBytes("UTF-8"));
        files = new LogFiles(logs);
    }

    private static List<String> nomes(List<LogFileInfo> infos) {
        List<String> r = new ArrayList<>();
        for (LogFileInfo i : infos) r.add(i.getName());
        return r;
    }

    @Test
    void listaSoCatalinaComOutPrimeiroEDepoisMaisNovo() {
        assertEquals(Arrays.asList("catalina.out", "catalina.2026-12-18.log", "catalina.2026-12-17.log"),
                nomes(files.list()));
    }

    @Test
    void listaTamanho() {
        assertEquals(2L, files.list().get(0).getSize());
    }

    @Test
    void resolveRecusaNomesInvalidos() {
        for (String n : Arrays.asList("../segredo.txt", "catalina.out/../../segredo.txt",
                "localhost.2026-12-18.log", "catalina.2026-12-18.log.gz", "CATALINA.OUT", "",
                "catalina.2026-12-19.log")) {
            assertFalse(files.resolve(n).isPresent(), n);
        }
    }

    @Test
    void resolveRecusaNulo() {
        assertFalse(files.resolve(null).isPresent());
    }

    @Test
    void resolveAceitaValido() {
        assertTrue(files.resolve("catalina.out").isPresent());
    }

    @Test
    void arquivoQueSomeDuranteAListagemEIgnorado() {
        // simula a corrida da rotação: o arquivo sumiu entre a varredura e a leitura dos metadados
        assertNull(LogFiles.info(tmp.resolve("logs").resolve("catalina.2026-12-16.log")));
    }

    @Test
    void listaVaziaSeDiretorioNaoExiste() {
        assertTrue(new LogFiles(tmp.resolve("nao-existe")).list().isEmpty());
    }
}
