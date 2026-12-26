package br.isgh.logtomcat.dockeragent.logs;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Agrupa linhas do Docker em entradas: uma linha com data ou nivel abre uma nova. */
public class EntryGrouper {

    static final int MAX_ENTRY_CHARS = 1024 * 1024;
    private static final int LEVEL_SCAN_CHARS = 80;
    private static final String LEVELS = "TRACE|DEBUG|INFO|WARN|WARNING|ERROR|FATAL|SEVERE";

    private static final String DATE = "(?:\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}|\\d{2}-\\w{3}-\\d{4} \\d{2}:)";
    /** Nivel entre colchetes, em qualquer caixa (ex.: [info] do RabbitMQ). */
    private static final String BRACKETED = "\\[((?i:" + LEVELS + "))\\]";

    private static final Pattern START = Pattern.compile(
            "^(?:" + DATE + "|\\[?(?:" + LEVELS + ")\\b|" + BRACKETED + ")");
    /** Fora dos colchetes ou da posicao logo apos a data, so maiusculas: "error" no meio do texto nao e nivel. */
    private static final Pattern LEVEL = Pattern.compile(
            "^" + DATE + "\\S*\\s+((?i:" + LEVELS + "))(?=[\\s\\]:]|$)|" + BRACKETED + "|\\b(" + LEVELS + ")\\b");

    private final ZoneId zone;
    private LocalDateTime timestamp;
    private String level;
    private StringBuilder text;
    private boolean truncated;

    public EntryGrouper(ZoneId zone) {
        this.zone = zone;
    }

    /** Devolve a entrada anterior quando a linha comeca uma nova. */
    public Optional<LogEntry> accept(DockerLine line) {
        boolean opens = text == null || START.matcher(line.text()).find();
        if (!opens) {
            append(line.text());
            return Optional.empty();
        }
        Optional<LogEntry> done = flush();
        timestamp = line.timestamp() == null ? null : LocalDateTime.ofInstant(line.timestamp(), zone);
        level = detectLevel(line.text());
        text = new StringBuilder();
        truncated = false;
        append(line.text());
        return done;
    }

    public Optional<LogEntry> flush() {
        if (text == null) {
            return Optional.empty();
        }
        LogEntry e = new LogEntry(timestamp, level, text.toString());
        text = null;
        timestamp = null;
        level = null;
        return Optional.of(e);
    }

    private void append(String s) {
        if (truncated) {
            return;
        }
        String piece = text.length() == 0 ? s : "\n" + s;
        int room = MAX_ENTRY_CHARS - text.length();
        if (piece.length() > room) {
            text.append(piece, 0, room);
            truncated = true;
        } else {
            text.append(piece);
        }
    }

    private static String detectLevel(String s) {
        Matcher m = LEVEL.matcher(s.length() > LEVEL_SCAN_CHARS ? s.substring(0, LEVEL_SCAN_CHARS) : s);
        if (!m.find()) {
            return null;
        }
        String found = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3);
        String name = found.toUpperCase(Locale.ROOT);
        return switch (name) {
            case "WARNING" -> "WARN";
            case "SEVERE" -> "ERROR";
            default -> name;
        };
    }
}
