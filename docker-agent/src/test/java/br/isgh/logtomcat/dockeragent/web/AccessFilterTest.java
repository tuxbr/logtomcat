package br.isgh.logtomcat.dockeragent.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.isgh.logtomcat.dockeragent.config.AgentProperties;
import br.isgh.logtomcat.dockeragent.docker.DockerGateway;
import br.isgh.logtomcat.dockeragent.support.FakeGateway;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

class AccessFilterTest {

    @TestConfiguration
    static class Fake {
        @Bean
        @Primary
        DockerGateway fakeGateway() {
            return new FakeGateway();
        }
    }

    @SpringBootTest(properties = "logagent.auth-token=")
    @AutoConfigureMockMvc
    @Import(Fake.class)
    @Nested
    class SemToken {
        @Autowired MockMvc mvc;

        @Test
        void semTokenConfigurado503() throws Exception {
            mvc.perform(get("/api/info"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(content().json("{\"error\":\"NOT_CONFIGURED\"}"));
        }
    }

    @SpringBootTest(properties = "logagent.auth-token=segredo")
    @AutoConfigureMockMvc
    @Import(Fake.class)
    @Nested
    class ComToken {
        @Autowired MockMvc mvc;

        @Test
        void tokenErrado401() throws Exception {
            mvc.perform(get("/api/info").header("Authorization", "Bearer outro"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().json("{\"error\":\"UNAUTHORIZED\"}"));
            mvc.perform(get("/api/info")).andExpect(status().isUnauthorized());
        }

        @Test
        void info() throws Exception {
            mvc.perform(get("/api/info").header("Authorization", "Bearer segredo"))
                    .andExpect(status().isOk())
                    .andExpect(content().json(
                            "{\"agentVersion\":\"1.0.0\",\"logsDir\":\"docker\",\"serverInfo\":\"Docker 27.3.1\"}"));
        }
    }

    @SpringBootTest(properties = {"logagent.auth-token=segredo", "logagent.allowed-ips=10.0.0.5,192.168.1.0/24"})
    @AutoConfigureMockMvc
    @Import(Fake.class)
    @Nested
    class ComIps {
        @Autowired MockMvc mvc;

        private org.springframework.test.web.servlet.ResultActions from(String ip) throws Exception {
            return mvc.perform(get("/api/info").header("Authorization", "Bearer segredo")
                    .with(r -> { r.setRemoteAddr(ip); return r; }));
        }

        @Test
        void ipForaDaLista403() throws Exception {
            from("10.0.0.9").andExpect(status().isForbidden());
            from("10.0.0.5").andExpect(status().isOk());
        }

        @Test
        void cidrAceitaFaixa() throws Exception {
            from("192.168.1.77").andExpect(status().isOk());
            from("192.168.2.1").andExpect(status().isForbidden());
        }
    }

    /** Formas de URI que o container decodifica/normaliza para /api/...; nenhuma pode escapar do filtro. */
    static final List<String> DESVIOS = List.of(
            "/api;x=1/files", "/%61pi/files", "//api/files", "/api/./files", "/api/files/x;y/tail",
            "/API/files", "/api/files%2Fx/tail");

    static HttpResponse<String> send(int port, String path, String token) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET();
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    /** Servidor real: o MockMvc nao reproduz a decodificacao do Tomcat (;params, %61). */
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {"logagent.auth-token=segredo", "logagent.containers=chatbot-api"})
    @Import(Fake.class)
    @Nested
    class CaminhosDisfarcados {
        @LocalServerPort int port;

        @Test
        void semTokenNuncaPassa() throws Exception {
            for (String path : DESVIOS) {
                HttpResponse<String> r = send(port, path, null);
                assertThat(r.statusCode()).as(path).isIn(400, 401, 404);
                assertThat(r.body()).as(path).doesNotContain("chatbot-api");
            }
        }

        @Test
        void tokenErradoNuncaPassa() throws Exception {
            for (String path : DESVIOS) {
                assertThat(send(port, path, "outro").statusCode()).as(path).isIn(400, 401, 404);
            }
        }

        @Test
        void comTokenFormasAmbiguasViram400() throws Exception {
            for (String path : List.of("/api;x=1/files", "/%61pi/files", "/api/files/x;y/tail", "/api/files/chatbot%2Dapi/tail")) {
                HttpResponse<String> r = send(port, path, "segredo");
                assertThat(r.statusCode()).as(path).isEqualTo(400);
                assertThat(r.body()).as(path).isEqualTo("{\"error\":\"BAD_REQUEST\"}");
            }
            // %2F o proprio Tomcat recusa antes do filtro (400 sem JSON)
            assertThat(send(port, "/api/files%2Fx/tail", "segredo").statusCode()).isEqualTo(400);
        }

        @Test
        void foraDeApiTambemExigeToken() throws Exception {
            assertThat(send(port, "/", null).statusCode()).isEqualTo(401);
            assertThat(send(port, "/qualquer", null).statusCode()).isEqualTo(401);
        }

        @Test
        void caminhoNormalContinuaFuncionando() throws Exception {
            HttpResponse<String> r = send(port, "/api/files", "segredo");
            assertThat(r.statusCode()).isEqualTo(200);
            assertThat(r.body()).contains("chatbot-api");
        }
    }

    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {"logagent.auth-token=segredo", "logagent.containers=chatbot-api",
                    "logagent.allowed-ips=10.0.0.5"})
    @Import(Fake.class)
    @Nested
    class CaminhosDisfarcadosComIpBloqueado {
        @LocalServerPort int port;

        @Test
        void ipForaDaListaRecebe403EmTodasAsFormas() throws Exception {
            for (String path : DESVIOS) {
                HttpResponse<String> r = send(port, path, "segredo");
                assertThat(r.statusCode()).as(path).isIn(403, 400);
                assertThat(r.body()).as(path).doesNotContain("chatbot-api");
            }
            assertThat(send(port, "/api;x=1/files", "segredo").statusCode()).isEqualTo(403);
            assertThat(send(port, "/%61pi/files", "segredo").statusCode()).isEqualTo(403);
            assertThat(send(port, "/api/files", "segredo").statusCode()).isEqualTo(403);
        }
    }

    @Nested
    class RegrasDeIp {
        private AgentProperties props(String... rules) {
            return new AgentProperties("segredo", null, null, null, 0, 0, 0, null, List.of(rules), null);
        }

        @Test
        void regrasValidasSobem() {
            assertThatCode(() -> new AccessFilter(props("10.0.0.5", "192.168.1.0/24", "::1", "fd00::/8", "0.0.0.0/0")))
                    .doesNotThrowAnyException();
        }

        @Test
        void hostnameOuRegraMalformadaImpedeASubida() {
            for (String rule : List.of("backend", "meu-host.local", "10.0.0.0/33", "10.0.0.x", "300.1.1.1",
                    "10.0.0.0/", "10.0.0.0/abc", "::1/129", "10.0.0", "fe80::1%eth0")) {
                assertThatThrownBy(() -> new AccessFilter(props(rule)))
                        .as(rule)
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining(rule);
            }
        }
    }
}
