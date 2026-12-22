package br.isgh.logtomcat.dockeragent.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.docker.ServiceRef;
import br.isgh.logtomcat.dockeragent.support.FakeGateway;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** LOGAGENT_CONTAINERS=* e LOGAGENT_SERVICES=*, com LOGAGENT_EXCLUDE. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "logagent.auth-token=segredo",
        "logagent.containers=*",
        "logagent.services=*",
        "logagent.exclude=logagent-docker"})
@AutoConfigureMockMvc
@Import(WildcardTest.Fake.class)
class WildcardTest {

    @TestConfiguration
    static class Fake {
        @Bean
        @Primary
        FakeGateway fakeGateway() {
            return new FakeGateway();
        }
    }

    @Autowired MockMvc mvc;
    @LocalServerPort int port;
    @Autowired FakeGateway gateway;

    @BeforeEach
    void setUp() {
        gateway.containers.clear();
        gateway.services.clear();
        gateway.lines.clear();
        gateway.manager(true);
        gateway.addContainer(new ContainerRef("c1", "portal", null, true, Instant.ofEpochMilli(1000)), List.of());
        gateway.addContainer(new ContainerRef("c2", "parado", null, false, Instant.ofEpochMilli(2000)),
                List.of("2026-01-01T10:00:00Z fim"));
        gateway.addContainer(new ContainerRef("c3", "logagent-docker", null, true, Instant.ofEpochMilli(3000)),
                List.of());
        gateway.addService(new ServiceRef("s1", "svc"), List.of());
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder b) {
        return b.header("Authorization", "Bearer segredo");
    }

    @Test
    void listaTodosOsAtivosMenosExcluidos() throws Exception {
        mvc.perform(auth(get("/api/files"))).andExpect(status().isOk()).andExpect(content().json("""
                [{"name":"portal","size":-1,"lastModified":1000},
                 {"name":"svc","size":-1,"lastModified":0}]""", JsonCompareMode.STRICT));
    }

    @Test
    void tailDeContainerParado() throws Exception {
        mvc.perform(auth(get("/api/files/parado/tail?lines=10")))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"lines\":[\"fim\"]}", JsonCompareMode.STRICT));
    }

    @Test
    void excluido404() throws Exception {
        mvc.perform(auth(get("/api/files/logagent-docker/tail"))).andExpect(status().isNotFound());
    }

    @Test
    void streamDeNomeExcluido404() throws Exception {
        mvc.perform(auth(get("/api/files/logagent-docker/stream"))).andExpect(status().isNotFound());
    }

    @Test
    void streamDeContainerDoCuringa() throws Exception {
        // ping curto: so ao escrever o servidor percebe que o cliente saiu; stream aberto trava o fim da suite
        SseFollow.pingIntervalMillis = 200;
        try {
            HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
            HttpResponse<InputStream> response = client.send(HttpRequest.newBuilder(URI.create(
                    "http://localhost:" + port + "/api/files/portal/stream"))
                    .header("Authorization", "Bearer segredo").build(), HttpResponse.BodyHandlers.ofInputStream());
            response.body().close();
            assertThat(response.statusCode()).isEqualTo(200);
            long end = System.currentTimeMillis() + 5000;
            while (gateway.activeFollows("c1") > 0 && System.currentTimeMillis() < end) {
                Thread.sleep(20);
            }
            assertThat(gateway.activeFollows("c1")).isZero();
        } finally {
            SseFollow.pingIntervalMillis = 15000;
        }
    }
}
