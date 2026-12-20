package br.isgh.logtomcat.dockeragent.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.assertj.core.api.Assertions.assertThat;

import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.docker.DockerGateway;
import br.isgh.logtomcat.dockeragent.docker.LogDriverUnsupportedException;
import br.isgh.logtomcat.dockeragent.docker.ServiceRef;
import br.isgh.logtomcat.dockeragent.support.FakeGateway;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = {
        "logagent.auth-token=segredo",
        "logagent.containers=chatbot-api,fantasma",
        "logagent.services=svc",
        "logagent.max-lines=5"})
@AutoConfigureMockMvc
@Import(FilesAndTailTest.Fake.class)
class FilesAndTailTest {

    @TestConfiguration
    static class Fake {
        @Bean
        @Primary
        FakeGateway fakeGateway() {
            return new FakeGateway();
        }
    }

    @Autowired MockMvc mvc;
    @Autowired FakeGateway gateway;

    @BeforeEach
    void setUp() {
        gateway.containers.clear();
        gateway.services.clear();
        gateway.lines.clear();
        gateway.manager(true);
        gateway.addContainer(new ContainerRef("c1", "chatbot-api", null, true, Instant.ofEpochMilli(1234)),
                List.of("2026-01-01T10:00:00.000000001Z um",
                        "2026-01-01T10:00:01Z dois",
                        "2026-01-01T10:00:02Z tres"));
        gateway.addService(new ServiceRef("s1", "svc"), List.of(
                "2026-01-01T10:00:01Z r1-a",
                "2026-01-01T10:00:03Z r1-b",
                "2026-01-01T10:00:02Z r2-a",
                "2026-01-01T10:00:04Z r2-b"));
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder b) {
        return b.header("Authorization", "Bearer segredo");
    }

    @Test
    void listaUmItemPorNomeConfigurado() throws Exception {
        mvc.perform(auth(get("/api/files")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        [{"name":"chatbot-api","size":-1,"lastModified":1234},
                         {"name":"fantasma","size":-1,"lastModified":0},
                         {"name":"svc","size":-1,"lastModified":0}]""", JsonCompareMode.STRICT));
    }

    @Test
    void tailSemCarimbo() throws Exception {
        mvc.perform(auth(get("/api/files/chatbot-api/tail?lines=2")))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"lines\":[\"dois\",\"tres\"]}", JsonCompareMode.STRICT));
        assertThat(gateway.lastRequest().tail()).isEqualTo(2);
    }

    @Test
    void tailDeServiceOrdenaPorCarimbo() throws Exception {
        mvc.perform(auth(get("/api/files/svc/tail?lines=3")))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"lines\":[\"r2-a\",\"r1-b\",\"r2-b\"]}", JsonCompareMode.STRICT));
    }

    @Test
    void naoConfigurado404() throws Exception {
        mvc.perform(auth(get("/api/files/naoconfigurado/tail")))
                .andExpect(status().isNotFound())
                .andExpect(content().json("{\"error\":\"NOT_FOUND\"}"));
    }

    @Test
    void acaoDesconhecida404() throws Exception {
        mvc.perform(auth(get("/api/files/chatbot-api/xyz"))).andExpect(status().isNotFound())
                .andExpect(content().json("{\"error\":\"NOT_FOUND\"}"));
    }

    @Test
    void driverSemLeitura() throws Exception {
        gateway.failLogs("c1", new LogDriverUnsupportedException("sem leitura"));
        mvc.perform(auth(get("/api/files/chatbot-api/tail")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().json("{\"error\":\"LOG_DRIVER_UNSUPPORTED\"}"));
    }

    @Test
    void linesNaoNumerico400() throws Exception {
        mvc.perform(auth(get("/api/files/chatbot-api/tail?lines=abc")))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"error\":\"BAD_REQUEST\",\"message\":\"Par\u00e2metro lines inv\u00e1lido\"}"));
    }

    @Test
    void linesZeroENegativoViramUm() throws Exception {
        mvc.perform(auth(get("/api/files/chatbot-api/tail?lines=0")))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"lines\":[\"tres\"]}", JsonCompareMode.STRICT));
        mvc.perform(auth(get("/api/files/chatbot-api/tail?lines=-5")))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"lines\":[\"tres\"]}", JsonCompareMode.STRICT));
    }

    @Test
    void rotaDesconhecida404Json() throws Exception {
        mvc.perform(auth(get("/api/nope")))
                .andExpect(status().isNotFound())
                .andExpect(content().json("{\"error\":\"NOT_FOUND\"}"));
    }

    @Test
    void erroInesperado500Json() throws Exception {
        gateway.failLogs("c1", new IllegalStateException("boom"));
        mvc.perform(auth(get("/api/files/chatbot-api/tail")))
                .andExpect(status().isInternalServerError())
                .andExpect(content().json("{\"error\":\"INTERNAL\"}"));
    }

    @Test
    void linesAcimaDoMaximoELimitado() throws Exception {
        mvc.perform(auth(get("/api/files/chatbot-api/tail?lines=999"))).andExpect(status().isOk());
        assertThat(gateway.lastRequest().tail()).isEqualTo(5);
    }
}
