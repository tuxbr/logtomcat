package br.isgh.logtomcat.logs;

import static org.assertj.core.api.Assertions.assertThat;

import br.isgh.logtomcat.group.AccessGroupRepository;
import br.isgh.logtomcat.group.ServerAction;
import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.server.ServerRepository;
import br.isgh.logtomcat.server.TokenCipher;
import br.isgh.logtomcat.support.FakeAgent;
import br.isgh.logtomcat.support.Grants;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.support.Users;
import br.isgh.logtomcat.user.UserRepository;
import br.isgh.logtomcat.web.AsyncHandoffFilter;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * Todo corpo async do proxy (sucesso e erros) so pode tocar na resposta depois que a thread do Tomcat saiu de todos
 * os filtros; senao o flushBuffer da tarefa async corre com o HeaderWriterFilter (NPE intermitente no Tomcat).
 * Teste deterministico: o corpo e executado enquanto a "thread do Tomcat" ainda esta dentro da cadeia de filtros.
 */
@SpringBootTest
class LogProxyHandoffTest {
    @Autowired LogProxyController controller;
    @Autowired ServerRepository servers;
    @Autowired AccessGroupRepository groups;
    @Autowired UserRepository users;
    @Autowired TokenCipher cipher;
    @Autowired PasswordEncoder encoder;

    FakeAgent fake = new FakeAgent();

    @AfterEach
    void stop() { fake.close(); }

    private void assertEsperaASaidaDosFiltros(String baseUrl, String name, String op, String expectedBody) throws Exception {
        groups.deleteAll();
        servers.deleteAll();
        users.deleteAll();
        AppUser joao = Users.leitor(users, "joao", "x", encoder);
        Server s = servers.save(new Server("a", baseUrl, "9", cipher.encrypt("tok")));
        Grants.grant(groups, "todos", ServerAction.GRANTABLE, List.of(s), List.of(joao));
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/servers/" + s.getId() + "/files/" + name + "/" + op);
        MockHttpServletResponse res = new MockHttpServletResponse();
        AtomicReference<ResponseEntity<StreamingResponseBody>> entity = new AtomicReference<>();
        AtomicReference<Thread> task = new AtomicReference<>();
        AtomicReference<Integer> writtenWhileInFilter = new AtomicReference<>();

        new AsyncHandoffFilter().doFilter(req, res, new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest rq, jakarta.servlet.ServletResponse rs) throws java.io.IOException {
                ResponseEntity<StreamingResponseBody> e = "stream".equals(op)
                        ? controller.stream(s.getId(), name, req, res, () -> "joao")
                        : controller.download(s.getId(), name, req, res, () -> "joao");
                entity.set(e);
                // a "tarefa async" comeca agora, com a thread do Tomcat ainda nos filtros
                Thread t = Thread.ofVirtual().start(() -> {
                    try {
                        e.getBody().writeTo(res.getOutputStream());
                    } catch (java.io.IOException ex) {
                        throw new IllegalStateException(ex);
                    }
                });
                task.set(t);
                try {
                    t.join(300);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
                writtenWhileInFilter.set(res.getContentAsByteArray().length);
            }
        });
        task.get().join(5000);

        assertThat(writtenWhileInFilter.get()).as("corpo escrito antes de a thread do Tomcat sair dos filtros").isZero();
        assertThat(res.getContentAsString()).isEqualTo(expectedBody);
    }

    private static String sseError(String code) {
        return "event: error\ndata: {\"error\":\"" + code + "\"}\n\n";
    }

    @Test
    void erroDoAgente429EsperaOHandoff() throws Exception {
        fake.respond("/api/files/lota.log/stream", 429, "{\"error\":\"TOO_MANY_STREAMS\"}");
        assertEsperaASaidaDosFiltros(fake.baseUrl(), "lota.log", "stream", sseError("TOO_MANY_STREAMS"));
    }

    @Test
    void erroDoAgente404EsperaOHandoff() throws Exception {
        fake.respond("/api/files/nada.log/download", 404, "{\"error\":\"NOT_FOUND\"}");
        assertEsperaASaidaDosFiltros(fake.baseUrl(), "nada.log", "download", "{\"error\":\"NOT_FOUND\"}");
    }

    @Test
    void agenteIndisponivelEsperaOHandoff() throws Exception {
        assertEsperaASaidaDosFiltros("http://127.0.0.1:1", "x.log", "stream", sseError("AGENT_UNAVAILABLE"));
    }

    @Test
    void erro5xxDoAgenteEsperaOHandoff() throws Exception {
        fake.respond("/api/files/ruim.log/stream", 500, "{}");
        assertEsperaASaidaDosFiltros(fake.baseUrl(), "ruim.log", "stream", sseError("AGENT_ERROR"));
    }

    @Test
    void downloadComSucessoEsperaOHandoff() throws Exception {
        fake.respond("/api/files/ok.log/download", 200, "conteudo", "text/plain", 0);
        assertEsperaASaidaDosFiltros(fake.baseUrl(), "ok.log", "download", "conteudo");
    }
}
