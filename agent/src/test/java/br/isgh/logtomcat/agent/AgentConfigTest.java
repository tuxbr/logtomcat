package br.isgh.logtomcat.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class AgentConfigTest {

    @Test
    void padroes() {
        AgentConfig c = AgentConfig.from(new Properties(), Collections.<String, String>emptyMap(), "/opt/t");
        assertEquals(Paths.get("/opt/t", "logs"), c.logsDir());
        assertEquals(10000, c.maxLines());
        assertEquals(268435456L, c.maxScanBytes());
        assertEquals(16777216L, c.maxTailBytes());
        assertEquals(10, c.maxStreams());
        assertEquals(StandardCharsets.UTF_8, c.charset());
        assertNull(c.authToken());
        assertEquals("dd-MMM-yyyy HH:mm:ss.SSS", c.timestampPattern());
    }

    @Test
    void envSobrepoeProps() {
        Properties p = new Properties();
        p.setProperty("max.lines", "5");
        Map<String, String> env = new HashMap<>();
        env.put("LOGAGENT_MAX_LINES", "7");
        assertEquals(7, AgentConfig.from(p, env, "/opt/t").maxLines());
    }

    @Test
    void propsSobrepoemPadrao() {
        Properties p = new Properties();
        p.setProperty("max.lines", "5");
        p.setProperty("auth.token", "abc");
        p.setProperty("logs.dir", "/var/log/t");
        AgentConfig c = AgentConfig.from(p, Collections.<String, String>emptyMap(), "/opt/t");
        assertEquals(5, c.maxLines());
        assertEquals("abc", c.authToken());
        assertEquals(Paths.get("/var/log/t"), c.logsDir());
    }
}
