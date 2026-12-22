package br.isgh.logtomcat.dockeragent.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.isgh.logtomcat.dockeragent.DockerAgentApplication;
import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.support.FakeGateway;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;

/**
 * Ao fechar o contexto (SIGTERM do docker stop), streams abertos terminam na hora em vez de segurar o
 * desligamento gracioso. Sobe um contexto proprio (nao o do cache do Spring Test), pois o teste o fecha.
 */
class StreamShutdownTest {

    private final FakeGateway gateway = new FakeGateway();
    private ConfigurableApplicationContext ctx;

    @AfterEach
    void stop() {
        if (ctx != null) {
            ctx.close();
        }
    }

    /** Sem o Spring Test, o scan acharia as @TestConfiguration dos outros testes. */
    private static final class IgnoraTestConfiguration extends TypeExcludeFilter {
        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) {
            return reader.getAnnotationMetadata().isAnnotated(TestConfiguration.class.getName());
        }
    }

    private int start() {
        ctx = new SpringApplicationBuilder(DockerAgentApplication.class)
                .initializers(c -> {
                    c.getBeanFactory().registerSingleton("ignoraTestConfiguration", new IgnoraTestConfiguration());
                    ((GenericApplicationContext) c).registerBean("fakeGateway", FakeGateway.class, () -> gateway,
                            bd -> bd.setPrimary(true));
                })
                .run("--server.port=0", "--logagent.auth-token=segredo", "--logagent.containers=chatbot-api");
        return ctx.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
    }

    @Test
    void fecharOContextoEncerraStreamAbertoRapido() throws Exception {
        int port = start();
        gateway.addContainer(new ContainerRef("c1", "chatbot-api", null, true, Instant.now()), List.of());
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        HttpResponse<InputStream> r = client.send(HttpRequest.newBuilder(URI.create(
                "http://localhost:" + port + "/api/files/chatbot-api/stream"))
                .header("Authorization", "Bearer segredo").build(), HttpResponse.BodyHandlers.ofInputStream());
        assertThat(r.statusCode()).isEqualTo(200);
        try (InputStream body = r.body()) {
            assertThat(new String(body.readNBytes(6), StandardCharsets.UTF_8)).isEqualTo(": ok\n\n");

            long t0 = System.nanoTime();
            ctx.close();
            long closeMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);

            assertThat(closeMs).as("ctx.close()").isLessThan(2500);
            assertThat(body.readAllBytes()).as("fim normal do corpo, sem reset").isEmpty();
            assertThat(gateway.activeFollows("c1")).isZero();
        }
    }
}
