package br.isgh.logtomcat.agent;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Identifica o início de entradas do catalina (timestamp e nível). */
public class EntryParser {

    private static final Pattern LEVEL =
            Pattern.compile("^ (SEVERE|WARNING|INFO|CONFIG|FINER|FINEST|FINE)(?=\\s|$)");

    private final DateTimeFormatter formatter;
    private final int length;

    public EntryParser(String timestampPattern) {
        this.formatter = DateTimeFormatter.ofPattern(timestampPattern, Locale.ENGLISH);
        this.length = timestampPattern.length();
    }

    public LocalDateTime parseTimestamp(String line) {
        if (line == null || line.length() < length) {
            return null;
        }
        try {
            return LocalDateTime.parse(line.substring(0, length), formatter);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public String parseLevel(String line) {
        if (parseTimestamp(line) == null) {
            return null;
        }
        Matcher m = LEVEL.matcher(line.substring(length));
        return m.find() ? m.group(1) : null;
    }
}
