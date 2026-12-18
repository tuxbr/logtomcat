package br.isgh.logtomcat.agent.web;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.apache.catalina.Context;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.scan.StandardJarScanner;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

class ApiIT {

    static final String TOKEN = "segredo-de-teste";
    static final ObjectMapper JSON = new ObjectMapper();
    static final String CATALINA_OUT =
            "18-Dec-2026 14:05:40.001 INFO [main] org.apache.Inicio iniciando\n"
            + "18-Dec-2026 14:05:43.998 SEVERE [main] org.apache.Falha deu erro\n"
            + "\tat br.isgh.Classe.metodo(Classe.java:10)\n"
            + "18-Dec-2026 14:05:44.000 INFO [main] org.apache.Fim terminou\n";

    /** Referências fortes para que os níveis de log não se percam. */
    static final Logger TOMCAT_LOG = Logger.getLogger("org.apache");
    static final Logger AGENT_LOG = Logger.getLogger("br.isgh.logtomcat");

    @TempDir static Path base;
    static Server server;

    @BeforeAll
    static void iniciar() throws Exception {
        TOMCAT_LOG.setLevel(Level.SEVERE);
        AGENT_LOG.setLevel(Level.SEVERE);
        server = Server.start(base, "auth.token=" + TOKEN + "\nmax.lines=3\n");
    }

    @AfterAll
    static void parar() throws Exception {
        server.stop();
    }

    // ---------- infraestrutura ----------

    static final class Server {
        final Tomcat tomcat;
        final Path logs;
        final int port;

        private Server(Tomcat tomcat, Path logs, int port) {
            this.tomcat = tomcat;
            this.logs = logs;
            this.port = port;
        }

        static Server start(Path base, String properties) throws Exception {
            Path logs = Files.createDirectories(base.resolve("logs-teste"));
            Files.write(logs.resolve("catalina.out"), CATALINA_OUT.getBytes(StandardCharsets.UTF_8));
            Files.write(logs.resolve("catalina.2026-12-17.log"), "velho\n".getBytes(StandardCharsets.UTF_8));
            Path conf = Files.createDirectories(base.resolve("conf"));
            Files.write(conf.resolve("tomcat-users.xml"), "<users secreto/>".getBytes(StandardCharsets.UTF_8));
            String props = properties + "logs.dir=" + logs.toAbsolutePath().toString().replace('\\', '/') + "\n";
            Files.write(conf.resolve("logagent.properties"), props.getBytes(StandardCharsets.UTF_8));

            Tomcat tomcat = new Tomcat();
            tomcat.setBaseDir(base.toAbsolutePath().toString());
            tomcat.setPort(0);
            tomcat.getConnector();
            tomcat.setAddDefaultWebXmlToWebapp(false); // sem JSP nem DefaultServlet
            Context ctx = tomcat.addWebapp("/logagent", new File("src/main/webapp").getAbsolutePath());
            ((StandardJarScanner) ctx.getJarScanner()).setScanClassPath(false);
            tomcat.start();
            return new Server(tomcat, logs, tomcat.getConnector().getLocalPort());
        }

        void stop() throws Exception {
            tomcat.stop();
            tomcat.destroy();
        }

        HttpURLConnection get(String path, String token) throws IOException {
            HttpURLConnection c = (HttpURLConnection) new URL("http://localhost:" + port + "/logagent" + path)
                    .openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(5000);
            if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
            return c;
        }

        Resp call(String path) throws IOException {
            return call(path, TOKEN);
        }

        Resp call(String path, String token) throws IOException {
            HttpURLConnection c = get(path, token);
            int status = c.getResponseCode();
            InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
            byte[] body = in == null ? new byte[0] : readAll(in);
            return new Resp(status, body, c);
        }

        /** Abre um stream SSE por socket cru, para poder fechar a conexão de forma determinística. */
        Sse openStream(String file) throws IOException {
            return openStream(file, 0);
        }

        /** {@code receiveBuffer > 0} reduz o buffer de recepção do cliente (antes de conectar). */
        Sse openStream(String file, int receiveBuffer) throws IOException {
            Socket s = new Socket();
            if (receiveBuffer > 0) s.setReceiveBufferSize(receiveBuffer);
            s.connect(new java.net.InetSocketAddress("localhost", port), 5000);
            s.setSoTimeout(200);
            String req = "GET /logagent/api/files/" + file + "/stream HTTP/1.1\r\n"
                    + "Host: localhost\r\nAuthorization: Bearer " + TOKEN + "\r\nAccept: text/event-stream\r\n\r\n";
            s.getOutputStream().write(req.getBytes(StandardCharsets.US_ASCII));
            s.getOutputStream().flush();
            return new Sse(s);
        }
    }

    static final class Resp {
        final int status;
        final byte[] body;
        final HttpURLConnection conn;

        Resp(int status, byte[] body, HttpURLConnection conn) {
            this.status = status;
            this.body = body;
            this.conn = conn;
        }

        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        JsonNode json() throws IOException {
            return JSON.readTree(body);
        }
    }

    static final class Sse implements AutoCloseable {
        final Socket socket;
        final StringBuilder received = new StringBuilder();

        Sse(Socket socket) {
            this.socket = socket;
        }

        /** Lê até o texto recebido conter {@code expected} ou até 5 s; devolve se encontrou. */
        boolean await(String expected) throws IOException {
            long deadline = System.currentTimeMillis() + 5000;
            byte[] buf = new byte[8192];
            InputStream in = socket.getInputStream();
            while (received.indexOf(expected) < 0 && System.currentTimeMillis() < deadline) {
                try {
                    int n = in.read(buf);
                    if (n < 0) break;
                    received.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                } catch (SocketTimeoutException e) {
                    // continua até o prazo
                }
            }
            return received.indexOf(expected) >= 0;
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = i.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    static void append(Path file, String text) throws IOException {
        Files.write(file, text.getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
    }

    // ---------- autenticação ----------

    @Test
    void semTokenDa401() throws Exception {
        Resp r = server.call("/api/info", null);
        assertEquals(401, r.status);
        assertEquals("UNAUTHORIZED", r.json().get("error").asText());
    }

    @Test
    void tokenErradoDa401() throws Exception {
        Resp r = server.call("/api/info", "outro");
        assertEquals(401, r.status);
        assertEquals("UNAUTHORIZED", r.json().get("error").asText());
    }

    @Test
    void esquemaDiferenteDeBearerDa401() throws Exception {
        HttpURLConnection c = server.get("/api/info", null);
        c.setRequestProperty("Authorization", "Basic " + TOKEN);
        assertEquals(401, c.getResponseCode());
    }

    // ---------- rotas ----------

    @Test
    void info() throws Exception {
        Resp r = server.call("/api/info");
        assertEquals(200, r.status);
        assertTrue(r.conn.getContentType().startsWith("application/json"), r.conn.getContentType());
        JsonNode j = r.json();
        assertEquals("1.0.0", j.get("agentVersion").asText());
        assertTrue(j.get("serverInfo").asText().startsWith("Apache Tomcat/9"), j.get("serverInfo").asText());
        assertTrue(j.get("logsDir").asText().contains("logs-teste"));
    }

    @Test
    void files() throws Exception {
        Resp r = server.call("/api/files");
        assertEquals(200, r.status);
        JsonNode j = r.json();
        assertEquals("catalina.out", j.get(0).get("name").asText());
        assertEquals(CATALINA_OUT.getBytes(StandardCharsets.UTF_8).length, j.get(0).get("size").asLong());
        assertTrue(j.get(0).get("lastModified").asLong() > 0);
        assertEquals("catalina.2026-12-17.log", j.get(1).get("name").asText());
        assertEquals(2, j.size());
    }

    @Test
    void rotaDesconhecidaDa404() throws Exception {
        for (String p : new String[] {"/api/nada", "/api/files/catalina.out/apagar", "/api/files/catalina.out",
                "/api", "/api/files/catalina.out/tail/extra"}) {
            Resp r = server.call(p);
            assertEquals(404, r.status, p);
            assertEquals("NOT_FOUND", r.json().get("error").asText(), p);
        }
    }

    @Test
    void tail() throws Exception {
        Resp r = server.call("/api/files/catalina.out/tail?lines=2");
        assertEquals(200, r.status);
        JsonNode lines = r.json().get("lines");
        assertEquals(2, lines.size());
        assertEquals("18-Dec-2026 14:05:44.000 INFO [main] org.apache.Fim terminou", lines.get(1).asText());

        // max.lines=3 no servidor de teste
        assertEquals(3, server.call("/api/files/catalina.out/tail?lines=999999").json().get("lines").size());
        assertEquals(1, server.call("/api/files/catalina.out/tail?lines=0").json().get("lines").size());
        assertEquals(3, server.call("/api/files/catalina.out/tail").json().get("lines").size());

        Resp bad = server.call("/api/files/catalina.out/tail?lines=abc");
        assertEquals(400, bad.status);
        assertEquals("BAD_REQUEST", bad.json().get("error").asText());
    }

    @Test
    void tailDeArquivoInexistenteDa404() throws Exception {
        Resp r = server.call("/api/files/catalina.2020-01-01.log/tail");
        assertEquals(404, r.status);
        assertEquals("NOT_FOUND", r.json().get("error").asText());
    }

    @Test
    void search() throws Exception {
        Resp r = server.call("/api/files/catalina.out/search?text=SEVERE");
        assertEquals(200, r.status);
        JsonNode j = r.json();
        assertFalse(j.get("truncated").asBoolean());
        JsonNode e = j.get("entries").get(0);
        assertEquals(1, j.get("entries").size());
        assertEquals("2026-12-18T14:05:43.998", e.get("timestamp").asText());
        assertEquals("SEVERE", e.get("level").asText());
        assertTrue(e.get("text").asText().contains("\n\tat br.isgh.Classe.metodo"));

        Resp zeros = server.call("/api/files/catalina.out/search?text=terminou");
        assertEquals("2026-12-18T14:05:44.000", zeros.json().get("entries").get(0).get("timestamp").asText());

        Resp desde = server.call("/api/files/catalina.out/search?from=2026-12-18T14:05:41");
        assertEquals(200, desde.status);
        assertEquals(2, desde.json().get("entries").size());
        Resp ate = server.call("/api/files/catalina.out/search?to=2026-12-18T14:05:41");
        assertEquals(1, ate.json().get("entries").size());
        assertEquals("INFO", ate.json().get("entries").get(0).get("level").asText());

        Resp regex = server.call("/api/files/catalina.out/search?text=sev.re%7Cterminou&regex=TRUE");
        assertEquals(2, regex.json().get("entries").size());

        Resp limit = server.call("/api/files/catalina.out/search?limit=1");
        assertEquals(1, limit.json().get("entries").size());
        assertTrue(limit.json().get("truncated").asBoolean());

        Resp badRegex = server.call("/api/files/catalina.out/search?text=(%5B&regex=true");
        assertEquals(400, badRegex.status);
        assertEquals("BAD_REQUEST", badRegex.json().get("error").asText());
        assertTrue(badRegex.json().hasNonNull("message"));

        assertEquals(400, server.call("/api/files/catalina.out/search?from=lixo").status);
        assertEquals(400, server.call("/api/files/catalina.out/search?from=2026-02-30T10:00").status);
        assertEquals(400, server.call("/api/files/catalina.out/search?to=2026-13-40T99:00").status);
        assertEquals(400, server.call("/api/files/catalina.out/search?limit=x").status);
    }

    @Test
    void traversal() throws Exception {
        // Barra codificada (%2F), barra invertida (%5C) e byte nulo: o próprio Tomcat recusa com 400 antes de chegar à aplicação
        // (encodedSolidusHandling=reject, o padrão). O essencial é nunca devolver 200 nem o conteúdo.
        for (String p : new String[] {
                "/api/files/..%2Fconf%2Ftomcat-users.xml/tail",
                "/api/files/catalina.out%2F..%2F..%2Fx/tail",
                "/api/files/..%2F..%2Fconf%2Ftomcat-users.xml/download",
                "/api/files/..%5Cconf%5Ctomcat-users.xml/download",
                "/api/files/catalina.out%00/download"}) {
            Resp r = server.call(p);
            assertTrue(r.status == 404 || r.status == 400, p + " -> " + r.status);
            assertFalse(r.text().contains("secreto"), p);
        }
        // Nomes que chegam à aplicação: sempre 404.
        for (String p : new String[] {
                "/api/files/tomcat-users.xml/download",
                "/api/files/%2E%2E/download",
                "/api/files/CATALINA.OUT/download",
                "/api/files/catalina.2026-12-17.log.gz/download",
                "/api/files/logagent.properties/tail"}) {
            Resp r = server.call(p);
            assertEquals(404, r.status, p);
            assertFalse(r.text().contains("secreto"), p);
        }
    }

    @Test
    void download() throws Exception {
        Resp r = server.call("/api/files/catalina.out/download");
        assertEquals(200, r.status);
        assertArrayEquals(Files.readAllBytes(server.logs.resolve("catalina.out")), r.body);
        assertEquals("attachment; filename=\"catalina.out\"", r.conn.getHeaderField("Content-Disposition"));
        assertEquals(String.valueOf(r.body.length), r.conn.getHeaderField("Content-Length"));
        assertTrue(r.conn.getContentType().startsWith("text/plain"), r.conn.getContentType());
    }

    // ---------- stream ----------

    @Test
    void streamRecebeLinhas() throws Exception {
        try (Sse sse = server.openStream("catalina.2026-12-17.log")) {
            assertTrue(sse.await(": ok"), sse.received.toString());
            assertTrue(sse.received.toString().contains("text/event-stream"), sse.received.toString());
            append(server.logs.resolve("catalina.2026-12-17.log"), "nova\n");
            assertTrue(sse.await("event: lines\ndata: [\"nova\"]\n\n"), sse.received.toString());
        }
    }

    @Test
    void headNaoESuportado() throws Exception {
        HttpURLConnection c = server.get("/api/files/catalina.out/stream", TOKEN);
        c.setRequestMethod("HEAD");
        assertEquals(405, c.getResponseCode());
    }

    @Test
    void streamDeArquivoInexistenteDa404() throws Exception {
        assertEquals(404, server.call("/api/files/catalina.2020-01-01.log/stream").status);
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class SemTokenConfigurado {

        Server semToken;

        @BeforeAll
        void iniciar(@TempDir Path baseSemToken) throws Exception {
            semToken = Server.start(baseSemToken, "max.lines=3\n");
        }

        @AfterAll
        void parar() throws Exception {
            semToken.stop();
        }

        @Test
        void semTokenConfiguradoDa503() throws Exception {
            for (String token : new String[] {null, TOKEN, ""}) {
                Resp r = semToken.call("/api/info", token);
                assertEquals(503, r.status);
                assertEquals("NOT_CONFIGURED", r.json().get("error").asText());
            }
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class UmStreamNoMaximo {

        Server um;
        long pingOriginal;
        long stallOriginal;
        long fallbackOriginal;
        final List<LogRecord> severos = new CopyOnWriteArrayList<>();
        final Handler captura = new Handler() {
            @Override
            public void publish(LogRecord r) {
                if (r.getLevel().intValue() >= Level.SEVERE.intValue()) severos.add(r);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };

        @BeforeAll
        void iniciar(@TempDir Path baseUmStream) throws Exception {
            pingOriginal = StreamHandler.pingIntervalMillis;
            stallOriginal = StreamHandler.stallTimeoutMillis;
            fallbackOriginal = StreamHandler.completeFallbackMillis;
            StreamHandler.pingIntervalMillis = 100;
            StreamHandler.stallTimeoutMillis = 500;
            StreamHandler.completeFallbackMillis = 300;
            TOMCAT_LOG.addHandler(captura);
            um = Server.start(baseUmStream, "auth.token=" + TOKEN + "\nmax.streams=1\n");
        }

        @AfterAll
        void parar() throws Exception {
            um.stop();
            TOMCAT_LOG.removeHandler(captura);
            StreamHandler.pingIntervalMillis = pingOriginal;
            StreamHandler.stallTimeoutMillis = stallOriginal;
            StreamHandler.completeFallbackMillis = fallbackOriginal;
        }

        @Test
        void desconexaoNaoGeraLogSevero() throws Exception {
            severos.clear();
            Sse sse = openAccepted();
            assertTrue(sse.await(": ok"));
            sse.close();
            openAccepted().close();
            Thread.sleep(1000); // passa do complete() de segurança (300 ms)
            assertTrue(severos.isEmpty(), () -> "logs SEVERE: " + severos.get(0).getMessage());
        }

        @Test
        void clienteParadoEEncerradoELiberaVaga() throws Exception {
            try (Sse lento = um.openStream("catalina.out", 1024)) {
                assertTrue(lento.await(": ok"));
                StringBuilder linha = new StringBuilder();
                for (int i = 0; i < 200; i++) linha.append('x');
                linha.append('\n');
                StringBuilder bloco = new StringBuilder();
                for (int i = 0; i < 5000; i++) bloco.append(linha);
                for (int i = 0; i < 3; i++) append(um.logs.resolve("catalina.out"), bloco.toString());
                // o cliente lento continua conectado, sem ler: após stallTimeoutMillis a vaga volta
                openAccepted().close();
            }
        }

        @Test
        void streamAcimaDoLimiteDa429() throws Exception {
            try (Sse sse = openAccepted()) {
                Resp r = um.call("/api/files/catalina.out/stream");
                assertEquals(429, r.status);
                assertEquals("TOO_MANY_STREAMS", r.json().get("error").asText());
            }
            openAccepted().close();
        }

        @Test
        void streamLiberaVagaAoDesconectar() throws Exception {
            Sse sse = openAccepted();
            assertTrue(sse.await(": ok"));
            sse.close();
            openAccepted().close();
        }

        /** Tenta por até 5 s abrir um stream aceito (200); devolve-o aberto. */
        private Sse openAccepted() throws Exception {
            long deadline = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < deadline) {
                Sse sse = um.openStream("catalina.out");
                if (sse.await("\r\n\r\n") && sse.received.toString().startsWith("HTTP/1.1 200")) {
                    return sse;
                }
                sse.close();
                Thread.sleep(100);
            }
            fail("nenhuma vaga de stream liberada em 5 s");
            return null;
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class ClienteLento {

        Server srv;
        long pingOriginal;

        @BeforeAll
        void iniciar(@TempDir Path baseLento) throws Exception {
            pingOriginal = StreamHandler.pingIntervalMillis;
            StreamHandler.pingIntervalMillis = 100;
            srv = Server.start(baseLento, "auth.token=" + TOKEN + "\nmax.streams=5\n");
        }

        @AfterAll
        void parar() throws Exception {
            srv.stop();
            StreamHandler.pingIntervalMillis = pingOriginal;
        }

        @Test
        void clienteQueNaoLeNaoTravaOsOutrosStreams() throws Exception {
            try (Sse lento = srv.openStream("catalina.out", 1024);
                 Sse rapido = srv.openStream("catalina.2026-12-17.log")) {
                assertTrue(lento.await(": ok"));
                assertTrue(rapido.await(": ok"));
                // ~3 MiB que o cliente lento nunca lê: enche os buffers TCP do lado do servidor
                StringBuilder linha = new StringBuilder();
                for (int i = 0; i < 200; i++) linha.append('x');
                linha.append('\n');
                StringBuilder bloco = new StringBuilder();
                for (int i = 0; i < 5000; i++) bloco.append(linha);
                for (int i = 0; i < 3; i++) append(srv.logs.resolve("catalina.out"), bloco.toString());
                Thread.sleep(1500); // dá tempo de o poll do stream lento tentar escrever
                append(srv.logs.resolve("catalina.2026-12-17.log"), "marcador-rapido\n");
                assertTrue(rapido.await("marcador-rapido"), "o stream rápido parou de receber");
            }
        }
    }
}
