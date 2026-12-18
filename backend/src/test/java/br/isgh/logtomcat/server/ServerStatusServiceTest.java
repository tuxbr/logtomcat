package br.isgh.logtomcat.server;

import static org.assertj.core.api.Assertions.assertThat;

import br.isgh.logtomcat.agent.AgentClient;
import br.isgh.logtomcat.support.FakeAgent;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class ServerStatusServiceTest {
    static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-18T10:00:00Z");
        public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(java.time.ZoneId z) { return this; }
        public Instant instant() { return now; }
    }

    @Test
    void cacheDe30sPorId() throws Exception {
        TokenCipher cipher = new TokenCipher(Base64.getEncoder().encodeToString(new byte[32]));
        try (FakeAgent fake = new FakeAgent()) {
            fake.respond("/api/info", 200, "{\"serverInfo\":\"x\"}");
            MutableClock clock = new MutableClock();
            ServerStatusService svc = new ServerStatusService(new AgentClient(cipher, new ObjectMapper()), clock);
            Server s = new Server("a", fake.baseUrl(), null, cipher.encrypt("t"));
            java.lang.reflect.Field f = Server.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(s, 1L);

            assertThat(svc.status(s)).isEqualTo("ONLINE");
            assertThat(svc.status(s)).isEqualTo("ONLINE");
            assertThat(fake.requestCount()).isEqualTo(1);

            clock.now = clock.now.plus(Duration.ofSeconds(31));
            svc.status(s);
            assertThat(fake.requestCount()).isEqualTo(2);

            svc.evict(1L);
            svc.status(s);
            assertThat(fake.requestCount()).isEqualTo(3);
        }
    }
}
