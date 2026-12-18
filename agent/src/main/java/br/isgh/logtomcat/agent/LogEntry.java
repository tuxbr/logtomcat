package br.isgh.logtomcat.agent;

import java.time.LocalDateTime;

/** Entrada do log: linha inicial com timestamp mais as linhas de continuação (stack trace). */
public final class LogEntry {

    private final LocalDateTime timestamp;
    private final String level;
    private final String text;

    public LogEntry(LocalDateTime timestamp, String level, String text) {
        this.timestamp = timestamp;
        this.level = level;
        this.text = text;
    }

    public LocalDateTime getTimestamp() {
        return timestamp;
    }

    public String getLevel() {
        return level;
    }

    public String getText() {
        return text;
    }

    public LogEntry append(String line) {
        return new LogEntry(timestamp, level, text + "\n" + line);
    }
}
