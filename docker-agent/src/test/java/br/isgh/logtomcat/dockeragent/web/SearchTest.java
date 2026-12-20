package br.isgh.logtomcat.dockeragent.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.logs.LogService;
import br.isgh.logtomcat.dockeragent.support.FakeGateway;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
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
        "logagent.containers=chatbot-api",
        "logagent.timezone=America/Fortaleza",
        "logagent.max-scan-lines=3"})
@AutoConfigureMockMvc
@Import(SearchTest.Fake.class)
class SearchTest {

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
    @Autowired LogService service;

    @BeforeEach
    void setUp() {
        gateway.containers.clear();
        gateway.services.clear();
        gateway.lines.clear();
        gateway.hang = false;
    }

    @AfterEach
    void restore() {
        service.setSearchTimeout(Duration.ofSeconds(10));
    }

    private void container(String... raw) {
        gateway.addContainer(new ContainerRef("c1", "chatbot-api", null, true, Instant.ofEpochMilli(1)), List.of(raw));
    }

    private MockHttpServletRequestBuilder search(String query) {
        return get("/api/files/chatbot-api/search?" + query).header("Authorization", "Bearer segredo");
    }

    @Test
    void fromETo() throws Exception {
        container("2026-12-19T19:30:00Z INFO ok");
        mvc.perform(search("from=2026-12-19T16:00&to=2026-12-19T17:00")).andExpect(status().isOk());
        assertThat(gateway.lastRequest().since()).isEqualTo(Instant.parse("2026-12-19T19:00:00Z"));
        assertThat(gateway.lastRequest().until()).isEqualTo(Instant.parse("2026-12-19T20:00:00Z"));
        assertThat(gateway.lastRequest().tail()).isNull();
    }

    @Test
    void semFromUsaTail() throws Exception {
        container("2026-12-19T19:30:00Z INFO a", "2026-12-19T19:30:01Z INFO b", "2026-12-19T19:30:02Z INFO c");
        mvc.perform(search("text=INFO"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"truncated\":true}"));
        assertThat(gateway.lastRequest().tail()).isEqualTo(3);

        gateway.lines.clear();
        gateway.containers.clear();
        container("2026-12-19T19:30:00Z INFO a", "2026-12-19T19:30:01Z INFO b");
        mvc.perform(search("text=INFO"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"truncated\":false}"));
    }

    @Test
    void comFromParaNoLimite() throws Exception {
        container("2026-12-19T19:30:00Z INFO l1", "2026-12-19T19:30:01Z INFO l2", "2026-12-19T19:30:02Z INFO l3",
                "2026-12-19T19:30:03Z INFO l4", "2026-12-19T19:30:04Z INFO l5");
        mvc.perform(search("from=2026-12-19T16:00"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"entries":[{"text":"INFO l1"},{"text":"INFO l2"},{"text":"INFO l3"}],"truncated":true}""", JsonCompareMode.LENIENT));
    }

    @Test
    void textoSemDiferenciarMaiusculas() throws Exception {
        container("2026-12-19T19:30:00Z ERROR falhou",
                "2026-12-19T19:30:00Z   at x.Y(Y.java) BOOM");
        mvc.perform(search("text=boom"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"entries":[{"level":"ERROR","text":"ERROR falhou\\n  at x.Y(Y.java) BOOM"}],"truncated":false}""",
                        JsonCompareMode.LENIENT));
    }

    @Test
    void regexInvalida() throws Exception {
        container("2026-12-19T19:30:00Z INFO x");
        mvc.perform(search("text=Fal(h&regex=true"))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"error\":\"BAD_REQUEST\"}"));
    }

    @Test
    void regexValida() throws Exception {
        container("2026-12-19T19:30:00Z INFO Falhou", "2026-12-19T19:30:01Z INFO Fallou", "2026-12-19T19:30:02Z INFO ok");
        mvc.perform(search("text=Fal(h|l)ou&regex=true"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"entries":[{"text":"INFO Falhou"},{"text":"INFO Fallou"}]}""", JsonCompareMode.LENIENT));
    }

    @Test
    void textoLiteralNaoEhRegex() throws Exception {
        container("2026-12-19T19:30:00Z INFO a.c", "2026-12-19T19:30:01Z INFO abc");
        mvc.perform(search("text=a.c"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"entries\":[{\"text\":\"INFO a.c\"}],\"truncated\":false}", JsonCompareMode.LENIENT));
    }

    @Test
    void limitUmComDuasCorrespondencias() throws Exception {
        container("2026-12-19T19:30:00Z INFO erro 1", "2026-12-19T19:30:01Z INFO erro 2");
        mvc.perform(search("text=erro&limit=1"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"entries\":[{\"text\":\"INFO erro 1\"}],\"truncated\":true}", JsonCompareMode.LENIENT));
    }

    @Test
    void jsonComTimestampFormatado() throws Exception {
        container("2026-12-19T19:30:00.123456789Z INFO ok");
        mvc.perform(search("text=ok"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"entries":[{"timestamp":"2026-12-19T16:30:00.123","level":"INFO","text":"INFO ok"}]}""", JsonCompareMode.LENIENT));
    }

    @Test
    void dataInvalida400() throws Exception {
        container("2026-12-19T19:30:00Z INFO ok");
        mvc.perform(search("from=ontem"))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"error\":\"BAD_REQUEST\"}"));
    }

    @Test
    void filtraEntradasForaDoIntervalo() throws Exception {
        container("2026-12-19T18:00:00Z INFO antes", "2026-12-19T19:30:00Z INFO dentro", "2026-12-19T21:00:00Z INFO depois");
        mvc.perform(search("from=2026-12-19T16:00&to=2026-12-19T17:00"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"entries\":[{\"text\":\"INFO dentro\"}],\"truncated\":false}", JsonCompareMode.LENIENT));
    }

    @Test
    void entradaSemCarimboCaiComFiltroDeTempo() throws Exception {
        container("sem carimbo INFO a");
        mvc.perform(search("from=2026-12-19T16:00"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"entries\":[],\"truncated\":false}", JsonCompareMode.LENIENT));
    }

    @Test
    void corteEmPrazo() throws Exception {
        container("2026-12-19T19:30:00Z INFO ok");
        gateway.hang = true;
        service.setSearchTimeout(Duration.ofMillis(200));
        long t0 = System.nanoTime();
        mvc.perform(search("text=ok"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"entries\":[{\"text\":\"INFO ok\"}],\"truncated\":true}", JsonCompareMode.LENIENT));
        assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void soToNaoMandaUntilAoDockerEFiltraLocalmente() throws Exception {
        // max-scan-lines=3; o fake aplica tail antes de until, como o Docker
        container("2026-12-19T18:00:00Z INFO a", "2026-12-19T18:10:00Z INFO b", "2026-12-19T21:00:00Z INFO c");
        mvc.perform(search("to=2026-12-19T15:30"))
                .andExpect(status().isOk())
                .andExpect(content().json(
                        "{\"entries\":[{\"text\":\"INFO a\"},{\"text\":\"INFO b\"}],\"truncated\":true}", JsonCompareMode.LENIENT));
        assertThat(gateway.lastRequest().until()).isNull();
        assertThat(gateway.lastRequest().since()).isNull();
        assertThat(gateway.lastRequest().tail()).isEqualTo(3);
    }

    @Test
    void soToComJanelaAnteriorAoTailAvisaTruncado() throws Exception {
        // container movimentado: a janela pedida ficou antes das ultimas 3 linhas
        container("2026-12-19T18:00:00Z INFO velho", "2026-12-19T21:00:00Z INFO n1", "2026-12-19T21:00:01Z INFO n2",
                "2026-12-19T21:00:02Z INFO n3");
        mvc.perform(search("to=2026-12-19T15:30"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"entries\":[],\"truncated\":true}", JsonCompareMode.LENIENT));
    }

    @Test
    void soToComPoucasLinhasNaoTrunca() throws Exception {
        container("2026-12-19T18:00:00Z INFO a", "2026-12-19T21:00:00Z INFO c");
        mvc.perform(search("to=2026-12-19T15:30"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"entries\":[{\"text\":\"INFO a\"}],\"truncated\":false}", JsonCompareMode.LENIENT));
        assertThat(gateway.lastRequest().until()).isNull();
    }
}
