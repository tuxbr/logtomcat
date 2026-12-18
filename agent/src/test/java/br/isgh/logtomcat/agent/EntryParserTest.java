package br.isgh.logtomcat.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDateTime;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class EntryParserTest {

    EntryParser p = new EntryParser("dd-MMM-yyyy HH:mm:ss.SSS");

    @Test
    void timestamp() {
        assertEquals(LocalDateTime.of(2026, 12, 18, 14, 5, 43, 998_000_000),
                p.parseTimestamp("18-Dec-2026 14:05:43.998 SEVERE [main] x"));
    }

    @Test
    void semTimestamp() {
        assertNull(p.parseTimestamp("\tat com.x.Y.z(Y.java:42)"));
        assertNull(p.parseTimestamp(""));
        assertNull(p.parseTimestamp("18-Dec-2026"));
    }

    @Test
    void nivel() {
        assertEquals("SEVERE", p.parseLevel("18-Dec-2026 14:05:43.998 SEVERE [main] x"));
        assertEquals("INFO", p.parseLevel("18-Dec-2026 14:05:43.998 INFO [main] x"));
        assertNull(p.parseLevel("18-Dec-2026 14:05:43.998 [main] x"));
        assertNull(p.parseLevel("\tat com.x.Y.z(Y.java:42)"));
    }

    @Test
    void independeDoLocaleDaJvm() {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("pt", "BR"));
            EntryParser parser = new EntryParser("dd-MMM-yyyy HH:mm:ss.SSS");
            assertEquals(LocalDateTime.of(2026, 12, 18, 14, 5, 43, 998_000_000),
                    parser.parseTimestamp("18-Dec-2026 14:05:43.998 SEVERE [main] x"));
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    void appendAcumulaLinhas() {
        LogEntry e = new LogEntry(LocalDateTime.of(2026, 12, 18, 0, 0), "SEVERE", "a");
        LogEntry e2 = e.append("b");
        assertEquals("a", e.getText());
        assertEquals("a\nb", e2.getText());
        assertEquals("SEVERE", e2.getLevel());
    }
}
