package br.isgh.logtomcat.dockeragent.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.dockeragent.docker.DockerGateway;
import br.isgh.logtomcat.dockeragent.support.FakeGateway;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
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
}
