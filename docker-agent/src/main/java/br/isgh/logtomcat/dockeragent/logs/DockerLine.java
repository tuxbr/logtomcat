package br.isgh.logtomcat.dockeragent.logs;

import java.time.Instant;
import java.time.format.DateTimeParseException;

/** Linha bruta do Docker: carimbo RFC 3339 (com nanos) seguido de espaco e texto. */
public record DockerLine(Instant timestamp, String text) {

    public static DockerLine parse(String raw) {
        String s = raw;
        if (s.endsWith("\n")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.endsWith("\r")) {
            s = s.substring(0, s.length() - 1);
        }
        int space = s.indexOf(' ');
        String head = space < 0 ? s : s.substring(0, space);
        if (head.length() >= 20 && head.charAt(10) == 'T') {
            try {
                return new DockerLine(Instant.parse(head), space < 0 ? "" : s.substring(space + 1));
            } catch (DateTimeParseException e) {
                // sem carimbo valido: a linha inteira e texto
            }
        }
        return new DockerLine(null, s);
    }
}
